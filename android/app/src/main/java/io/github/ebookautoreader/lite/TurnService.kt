package io.github.ebookautoreader.lite

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.Path
import android.graphics.Rect
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

class TurnService : AccessibilityService() {
    companion object {
        private const val DMM = "com.dmm.app.dmmbooks_google_play"
        private const val TB = "com.google.android.marvin.talkback"
        private const val READER = "com.dmm.app.dmmbooks.viewer.pbr.PublusReaderActivity"
        private const val POLL_MS = 50L
        private const val SWIPE_MS = 250L
        private const val SILENT_MS = 2500L
    }
    private data class Target(val id: Int, val bounds: Rect)
    private val h = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private val audio by lazy { requireNotNull(getSystemService(AudioManager::class.java)) }
    private val accessibility by lazy { requireNotNull(getSystemService(AccessibilityManager::class.java)) }
    private val power by lazy { requireNotNull(getSystemService(PowerManager::class.java)) }
    private val keyguard by lazy { requireNotNull(getSystemService(KeyguardManager::class.java)) }
    private val timing = Timing(SILENT_MS)
    @Volatile private var tts: TextToSpeech? = null
    @Volatile private var initialized = false
    @Volatile private var observing = false
    @Volatile private var epoch = 0
    private var connected = false
    private var engineEpoch = 0
    private var readerId: Int? = null
    private var target: Target? = null
    private var touch = false
    private var swiping = false
    private var gestureId = 0
    private var retryAt = 0L
    private var wake: PowerManager.WakeLock? = null
    private var sampling: ScheduledFuture<*>? = null
    private val refresh = Runnable { reconcile() }
    private val renewWake = object : Runnable {
        override fun run() {
            val lock = wake ?: return
            if (runCatching { lock.acquire(2 * 60 * 60 * 1000L) }.isFailure) {
                suspendReading()
                return
            }
            h.postDelayed(this, 30 * 60 * 1000L)
        }
    }
    private fun now() = SystemClock.elapsedRealtime()
    private fun log(s: String) = Log.i("EbookAutoTurn", "t=${now()} $s")
    private fun talkbackOn() = accessibility.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        .any { it.resolveInfo.serviceInfo.packageName == TB }
    private fun playing(): Boolean? = runCatching {
        audio.activePlaybackConfigurations.any {
            it.audioAttributes.usage == AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY &&
                (it.audioAttributes.contentType == AudioAttributes.CONTENT_TYPE_UNKNOWN ||
                    it.audioAttributes.contentType == AudioAttributes.CONTENT_TYPE_SPEECH)
        }
    }.getOrNull()
    private val settingsObserver = object : ContentObserver(h) {
        override fun onChange(selfChange: Boolean) {
            ReadingSilence.sync(this@TurnService)
            reconcile()
        }
    }
    private val engineObserver = object : ContentObserver(h) {
        override fun onChange(selfChange: Boolean) { connectTts() }
    }
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == NotificationManager.ACTION_NOTIFICATION_POLICY_ACCESS_GRANTED_CHANGED) {
                ReadingSilence.sync(this@TurnService)
                return
            }
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                touch = false
                suspendReading()
            } else reconcile()
        }
    }

    // Scope is always a confirmed DMM reader activity, never package alone.
    private fun readerWindow(): Target? {
        if (!power.isInteractive || keyguard.isKeyguardLocked) return null
        val ws = windows.filter { it.displayId == Display.DEFAULT_DISPLAY }
        if (ws.any { (it.isFocused || it.isActive) && it.root?.packageName?.toString() == "com.android.systemui" }) return null
        val w = ws.firstOrNull { it.isFocused && it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }
            ?: ws.firstOrNull { it.isActive && it.type == AccessibilityWindowInfo.TYPE_APPLICATION } ?: return null
        if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) return null
        val root = w.root ?: return null
        if (root.packageName?.toString() != DMM) return null
        if (root.className?.toString() == READER) readerId = w.id
        if (w.id != readerId) return null
        val b = Rect().also(w::getBoundsInScreen)
        if (b.width() < 200 || b.height() < 300 || menu(root, b)) return null
        return Target(w.id, b)
    }
    // Only control metadata; no node text, descriptions or book content.
    private fun menu(root: AccessibilityNodeInfo, b: Rect): Boolean {
        val queue = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
        val buttons = mutableListOf<Rect>()
        repeat(160) {
            val n = queue.removeFirstOrNull() ?: return false
            if (!n.isVisibleToUser) return@repeat
            val rect = Rect().also(n::getBoundsInScreen)
            val kind = n.className?.toString()
            if (rect.top >= b.bottom - b.height() / 4 && !rect.isEmpty) {
                if (kind == "android.widget.SeekBar" || (n.rangeInfo != null && rect.width() >= b.width() / 3)) return true
                if (n.isClickable && kind in listOf("android.widget.Button", "android.widget.ImageButton") &&
                    rect.width() <= b.width() / 3 && rect.height() <= b.height() / 8) {
                    buttons.add(rect)
                    val row = buttons.filter { kotlin.math.abs(it.centerY() - rect.centerY()) < rect.height() / 2 }
                    if (row.size >= 3 && row.maxOf { it.centerX() } - row.minOf { it.centerX() } > b.width() / 3) return true
                }
            }
            for (i in 0 until minOf(n.childCount, 160)) n.getChild(i)?.let(queue::addLast)
        }
        return false
    }
    override fun onServiceConnected() {
        super.onServiceConnected()
        if (connected) return
        connected = true
        contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, settingsObserver)
        contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ACCESSIBILITY_ENABLED), false, settingsObserver)
        contentResolver.registerContentObserver(Settings.Secure.getUriFor("tts_default_synth"), false, engineObserver)
        registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
            addAction(NotificationManager.ACTION_NOTIFICATION_POLICY_ACCESS_GRANTED_CHANGED)
        }, RECEIVER_NOT_EXPORTED)
        ReadingSilence.sync(this)
        connectTts()
        reconcile()
    }
    private fun connectTts() {
        val id = ++engineEpoch
        initialized = false
        resetTiming()
        val old = tts
        tts = null
        if (old != null) worker.execute { runCatching { old.shutdown() } }
        // Observe the system default engine only; never speak, stop or change its voice.
        tts = TextToSpeech(this) { status ->
            h.post {
                if (!connected || id != engineEpoch) return@post
                initialized = status == TextToSpeech.SUCCESS
                resetTiming()
                if (!initialized) {
                    log("tts_init_failed status=$status")
                    h.postDelayed({
                        if (connected && id == engineEpoch && !initialized) connectTts()
                    }, 2000)
                }
                reconcile()
            }
        }
    }
    @Suppress("DEPRECATION")
    private fun sample() {
        if (!observing || !initialized) return
        val e = epoch
        val client = tts ?: return
        val result = runCatching {
            val busy = client.isSpeaking
            // isSpeaking returns false even when disconnected. The public language
            // getter returns null for an unestablished connection (AOSP).
            val known = if (!busy && client.language == null) null else busy
            known to playing()
        }.getOrNull() ?: (null to null)
        val at = now()
        h.post {
            if (!observing || !initialized || e != epoch || client !== tts || now() - at > 150) return@post
            val due = timing.sample(at, result.first, result.second)
            if (due != Due.NONE && at >= retryAt) turn()
        }
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val dmm = event.packageName?.toString() == DMM
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && dmm) {
            val name = event.className?.toString()
            if (name == READER) readerId = event.windowId
            else if (name?.endsWith("Activity") == true) readerId = null
        }
        when (event.eventType) {
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START -> {
                if (!swiping && target != null) { touch = true; pauseSampling() }
            }
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_END -> {
                touch = false
            }
        }
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED || dmm) {
            if (!h.hasCallbacks(refresh)) h.post(refresh)
        }
    }
    private fun resetTiming() {
        epoch++
        timing.reset()
    }
    private fun pauseSampling() {
        if (!observing) return
        observing = false
        sampling?.cancel(false)
        sampling = null
        resetTiming()
    }
    private fun startSampling() {
        resetTiming()
        observing = true
        sampling = worker.scheduleWithFixedDelay({ sample() }, 0, POLL_MS, TimeUnit.MILLISECONDS)
    }
    @Suppress("DEPRECATION")
    private fun reconcile() {
        if (!connected || !talkbackOn()) {
            touch = false
            suspendReading()
            return
        }
        val next = readerWindow()
        if (next == null) {
            touch = false
            suspendReading()
            return
        }
        if (target != next) {
            if (swiping) { gestureId++; swiping = false; retryAt = now() + 1000 }
            target = next
            pauseSampling()
        }
        if (wake == null) {
            val lock = power.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK, "EbookAutoTurn:reading").apply { setReferenceCounted(false) }
            if (runCatching { lock.acquire(2 * 60 * 60 * 1000L) }.isFailure) {
                suspendReading()
                return
            }
            wake = lock
            h.postDelayed(renewWake, 30 * 60 * 1000L)
        }
        if (!swiping && !touch && !observing) startSampling()
    }
    private fun suspendReading() {
        if (target == null && !observing && !swiping && wake == null) return
        gestureId++
        swiping = false
        target = null
        pauseSampling()
        h.removeCallbacks(renewWake)
        wake?.let { if (it.isHeld) runCatching { it.release() } }
        wake = null
    }
    private fun turn() {
        val t = target ?: return
        val e = epoch
        reconcile()
        if (!observing || e != epoch || target != t || swiping || touch) return
        if (playing() != false) { resetTiming(); return }
        pauseSampling()
        swiping = true
        val id = ++gestureId
        val b = t.bounds
        fun x(f: Float) = b.left + b.width() * f
        fun y(f: Float) = b.top + b.height() * f
        val builder = GestureDescription.Builder().setDisplayId(Display.DEFAULT_DISPLAY)
        for (f in listOf(.43f, .57f)) {
            val path = Path().apply {
                moveTo(x(.22f), y(f))
                lineTo(x(.78f), y(f))
            }
            builder.addStroke(GestureDescription.StrokeDescription(path, 0, SWIPE_MS))
        }
        fun finish(delivered: Boolean) {
            if (id != gestureId || !swiping) return
            swiping = false
            // Delivery is not a page-change acknowledgement. No page inspection.
            retryAt = if (delivered) 0 else now() + 1000
            if (!delivered) log("gesture_failed")
            reconcile()
        }
        val accepted = runCatching {
            dispatchGesture(builder.build(), object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) { finish(true) }
                override fun onCancelled(gestureDescription: GestureDescription?) { finish(false) }
            }, h)
        }.getOrDefault(false)
        if (!accepted) finish(false)
        else h.postDelayed({ finish(false) }, 2500)
    }
    override fun onInterrupt() {
        if (!h.hasCallbacks(refresh)) h.post(refresh)
    }
    override fun onDestroy() {
        connected = false
        engineEpoch++
        suspendReading()
        initialized = false
        val old = tts
        tts = null
        if (old != null) worker.execute { runCatching { old.shutdown() } }
        worker.shutdown()
        h.removeCallbacksAndMessages(null)
        runCatching { contentResolver.unregisterContentObserver(settingsObserver) }
        runCatching { contentResolver.unregisterContentObserver(engineObserver) }
        runCatching { unregisterReceiver(screen) }
        ReadingSilence.sync(this)
        super.onDestroy()
    }
}
