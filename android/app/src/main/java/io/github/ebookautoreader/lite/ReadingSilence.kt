package io.github.ebookautoreader.lite

import android.app.AutomaticZenRule
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.service.notification.Condition
import android.service.notification.ZenPolicy
import android.util.Log

/** State is derived from Android, never from a persisted "reading" flag. */
internal object ReadingSilence {
    private const val TALKBACK = "com.google.android.marvin.talkback"
    private val conditionId = Uri.parse("condition://io.github.ebookautoreader.lite/talkback-reading")

    fun supported() = Build.VERSION.SDK_INT >= 35

    fun hasAccess(context: Context): Boolean =
        supported() && context.getSystemService(NotificationManager::class.java)
            ?.isNotificationPolicyAccessGranted == true

    fun sync(context: Context) {
        if (!supported()) return
        try {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (!nm.isNotificationPolicyAccessGranted) return
            val resolver = context.contentResolver
            val enabled = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                .orEmpty().split(':').mapNotNull(ComponentName::unflattenFromString)
            val active = Settings.Secure.getInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) != 0 &&
                enabled.any { it.packageName == TALKBACK } &&
                ComponentName(context, TurnService::class.java) in enabled

            // The API exposes this app's rules. Match only our stable condition URI,
            // not the display name or the phone's consolidated interruption filter.
            val rules = nm.automaticZenRules.filterValues { it.conditionId == conditionId }
            val condition = Condition(conditionId, "TalkBack読書", if (active) Condition.STATE_TRUE else Condition.STATE_FALSE)
            if (rules.isEmpty()) {
                if (!active) return
                val policy = ZenPolicy.Builder()
                    .disallowAllSounds()
                    .allowMedia(true)
                    .allowAlarms(true)
                    .allowPriorityChannels(false)
                    .hideAllVisualEffects()
                    .showInNotificationList(true)
                    .build()
                val rule = AutomaticZenRule.Builder("読書用サイレント", conditionId)
                    .setConfigurationActivity(ComponentName(context, SetupActivity::class.java))
                    .setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                    .setZenPolicy(policy)
                    .setEnabled(true)
                    .build()
                val id = nm.addAutomaticZenRule(rule)
                nm.setAutomaticZenRuleState(id, condition)
            } else {
                // Never update or remove other rules, or force-enable a disabled rule.
                for ((id, rule) in rules) {
                    if (rule.isEnabled) nm.setAutomaticZenRuleState(id, condition)
                }
            }
        } catch (e: Exception) {
            // Permission revocation or a system API failure must not stop reading.
            Log.w("EbookAutoTurn", "reading_silence_sync_failed", e)
        }
    }
}

/** One-shot reconciliation after reboot/unlock or an app update. No service. */
class ReadingSilenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) ReadingSilence.sync(context)
    }
}
