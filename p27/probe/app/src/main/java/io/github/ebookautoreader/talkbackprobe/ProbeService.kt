package io.github.ebookautoreader.talkbackprobe

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityWindowInfo
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Observes public state only. Never requests speech, stops other speech, turns pages or reads text. */
class ProbeService : AccessibilityService() {
    private val h=Handler(Looper.getMainLooper())
    private val worker=Executors.newSingleThreadScheduledExecutor()
    private val audio by lazy { requireNotNull(getSystemService(AudioManager::class.java)) }
    private val accessibility by lazy { requireNotNull(getSystemService(AccessibilityManager::class.java)) }
    private val power by lazy { requireNotNull(getSystemService(PowerManager::class.java)) }
    private val keyguard by lazy { requireNotNull(getSystemService(KeyguardManager::class.java)) }
    private val tb="com.google.android.marvin.talkback"
    private val dmm="com.dmm.app.dmmbooks_google_play"
    @Volatile private var tts:TextToSpeech?=null
    @Volatile private var initialized=false
    @Volatile private var scopeEpoch=0
    @Volatile private var observing=false
    private var registered=false
    private var scope=ProbeSession.Mode.OFF
    private var sessionGeneration=-1
    private var lastAudio:Boolean?=null
    private var lastBusy:Boolean?=null
    private var speechEvents=0
    private var samples=0
    private var maxQueryMs=0L
    private var workerStarted=false
    private fun now()=SystemClock.elapsedRealtime()
    private fun log(s:String)=Log.i("TtsStateProbe","t=${now()} $s")
    private fun enabled()=accessibility.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        .any{it.resolveInfo.serviceInfo.packageName==tb}
    private fun currentScope():ProbeSession.Mode {
        if(ProbeSession.mode==ProbeSession.Mode.OFF||now()>=ProbeSession.until||
            !power.isInteractive||keyguard.isKeyguardLocked||!enabled())return ProbeSession.Mode.OFF
        val w=windows.firstOrNull{it.isFocused&&it.type!=AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY}
            ?:windows.firstOrNull{it.isActive&&it.type==AccessibilityWindowInfo.TYPE_APPLICATION}
            ?:return ProbeSession.Mode.OFF
        if(w.type!=AccessibilityWindowInfo.TYPE_APPLICATION)return ProbeSession.Mode.OFF
        val pkg=w.root?.packageName?.toString()
        return when {
            ProbeSession.mode==ProbeSession.Mode.DMM_AUDIO&&pkg==dmm -> ProbeSession.Mode.DMM_AUDIO
            ProbeSession.mode==ProbeSession.Mode.FIXTURE&&pkg==packageName&&ProbeSession.fixtureVisible -> ProbeSession.Mode.FIXTURE
            else -> ProbeSession.Mode.OFF
        }
    }
    private fun refresh(){
        val next=currentScope()
        if(next==scope&&sessionGeneration==ProbeSession.generation)return
        if(scope!=ProbeSession.Mode.OFF)log("scope_end samples=$samples speechEvents=$speechEvents maxQueryMs=$maxQueryMs")
        observing=false;scopeEpoch++;scope=next;sessionGeneration=ProbeSession.generation
        lastAudio=null;lastBusy=null;samples=0;speechEvents=0;maxQueryMs=0
        if(scope!=ProbeSession.Mode.OFF){
            log("scope_start mode=$scope ttsInitialized=$initialized")
            observing=true
            observeAudio(audio.activePlaybackConfigurations,"snapshot")
        }
    }
    private fun observeAudio(configs:List<AudioPlaybackConfiguration>,source:String){
        if(!observing)return
        val active=configs.any{it.audioAttributes.usage==AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY&&
            it.audioAttributes.contentType in setOf(AudioAttributes.CONTENT_TYPE_UNKNOWN,AudioAttributes.CONTENT_TYPE_SPEECH)}
        if(active!=lastAudio){lastAudio=active;log("audio active=$active source=$source")}
    }
    private val cb=object:AudioManager.AudioPlaybackCallback(){
        override fun onPlaybackConfigChanged(configs:MutableList<AudioPlaybackConfiguration>){
            refresh();observeAudio(configs,"callback")
        }
    }
    private fun sample(){
        if(!observing||!initialized)return
        val e=scopeEpoch
        val begin=now()
        val busy=runCatching{tts?.isSpeaking}.getOrNull()
        val finish=now()
        h.post {
            if(!observing||e!=scopeEpoch)return@post
            samples++;maxQueryMs=maxOf(maxQueryMs,finish-begin)
            if(busy==null){if(lastBusy!=null){lastBusy=null;log("tts_query_unavailable")};return@post}
            if(lastBusy!=busy){lastBusy=busy;log("tts busy=$busy sampleAt=$finish queryMs=${finish-begin} audio=$lastAudio")}
        }
    }
    private val tick=object:Runnable{
        override fun run(){
            if(ProbeSession.mode!=ProbeSession.Mode.OFF&&now()>=ProbeSession.until)ProbeSession.stop()
            refresh()
            if(observing&&registered)runCatching{observeAudio(audio.activePlaybackConfigurations,"snapshot")}
            h.postDelayed(this,if(ProbeSession.mode==ProbeSession.Mode.OFF)500 else 200)
        }
    }
    override fun onServiceConnected(){
        super.onServiceConnected()
        if(workerStarted)return
        registered=runCatching{audio.registerAudioPlaybackCallback(cb,h)}.isSuccess
        // Default engine only. Do not change system/TalkBack engine or voice.
        tts=TextToSpeech(this){status ->
            h.post {
                initialized=status==TextToSpeech.SUCCESS
                log("tts_init status=$status defaultEngine=${tts?.defaultEngine}")
            }
        }
        workerStarted=true
        worker.scheduleWithFixedDelay({sample()},0,50,TimeUnit.MILLISECONDS)
        log("ready callback=$registered")
        h.post(tick)
    }
    override fun onAccessibilityEvent(event:AccessibilityEvent?){
        if(event==null)return
        if(event.eventType==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED||event.eventType==AccessibilityEvent.TYPE_WINDOWS_CHANGED)refresh()
        if(!observing)return
        if(event.eventType==AccessibilityEvent.TYPE_SPEECH_STATE_CHANGE){
            speechEvents++
            val bits=event.speechStateChangeTypes
            val source=when(event.packageName?.toString()){tb->"talkback";dmm->"dmm";null->"unknown";else->"other"}
            log("speech_state source=$source bits=$bits start=${bits and AccessibilityEvent.SPEECH_STATE_SPEAKING_START!=0} end=${bits and AccessibilityEvent.SPEECH_STATE_SPEAKING_END!=0} eventTime=${event.eventTime}")
        }
    }
    override fun onInterrupt(){if(observing)log("accessibility_interrupt")}
    override fun onDestroy(){
        observing=false;scopeEpoch++
        if(scope!=ProbeSession.Mode.OFF)log("scope_end samples=$samples speechEvents=$speechEvents maxQueryMs=$maxQueryMs")
        h.removeCallbacksAndMessages(null)
        if(registered)runCatching{audio.unregisterAudioPlaybackCallback(cb)}
        worker.shutdownNow()
        // Close only this read-only client's connection.
        tts?.shutdown();tts=null;initialized=false
        ProbeSession.stop()
        super.onDestroy()
    }
}
