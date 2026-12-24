package com.shlok.ezer.calls

import com.shlok.ezer.design.R as DesignR
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.shlok.ezer.feature.calls.R
import com.shlok.ezer.voice.R as VoiceR
import com.shlok.ezer.platform.R as PlatformR
import com.shlok.ezer.contracts.AppIntentExtras
import com.shlok.ezer.platform.AppLaunch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Telecom keeps its bound InCallService alive; we need a cancellable notification, not an idle FGS. */
internal fun callCompletedTitle(context: Context, number: String?, direction: CallDirection): String {
    val caller = number?.takeIf { it.isNotBlank() } ?: context.getString(R.string.calls_completed_notification_text)
    val titleRes = if (direction == CallDirection.OUTGOING) R.string.calls_completed_notification_title_outgoing
        else R.string.calls_completed_notification_title
    return "${context.getString(titleRes)} · $caller"
}

internal fun callSummaryText(context: Context, value: CallSummary): String? = buildList {
    value.purpose?.takeIf(String::isNotBlank)?.let { add("${context.getString(R.string.calls_summary_purpose)}: $it") }
    value.highlights.take(3).forEach { add("• $it") }
    value.actions.filter { it.status == CallFollowUp.Status.PENDING }.take(2)
        .forEach { add("• ${it.text}") }
}.joinToString("\n").take(700).ifBlank { null }

internal class CallNotifications(private val context: Context) {
    private val manager get() = context.getSystemService(NotificationManager::class.java)

    fun ready(): Boolean = runCatching {
        val notificationManager = manager ?: return false
        notificationManager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(VoiceR.string.calls_title), NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            },
        )
        notificationManager.createNotificationChannel(
            NotificationChannel(COMPLETED_CHANNEL, context.getString(R.string.calls_completed_notification_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                setShowBadge(true)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
        notificationManager.areNotificationsEnabled() &&
            notificationManager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }.getOrDefault(false)

    
    fun ownerAskReady(): Boolean = runCatching {
        val notificationManager = manager ?: return false
        notificationManager.createNotificationChannel(
            NotificationChannel(OWNER_ASK_CHANNEL, context.getString(R.string.calls_owner_ask_channel), NotificationManager.IMPORTANCE_HIGH).apply {
                setShowBadge(true)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
        notificationManager.areNotificationsEnabled() &&
            notificationManager.getNotificationChannel(OWNER_ASK_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }.getOrDefault(false)

    fun show(callId: String, message: String, ringing: Boolean): Boolean = runCatching {
        if (!ready()) return false
        val takeOverIntent = Intent(context, CallNotificationAction::class.java)
            .setAction(ACTION).setData(Uri.fromParts("ezer-call", callId, null))
        val takeOver = PendingIntent.getBroadcast(context, 0, takeOverIntent, PendingIntent.FLAG_IMMUTABLE)
        val openCalls = PendingIntent.getActivity(context, ID, AppLaunch.mainPage(context)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(AppIntentExtras.EXTRA_OPEN_CALLS, true), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val builder = Notification.Builder(context, CHANNEL)
            .setContentTitle(context.getString(DesignR.string.app_name)).setContentText(message)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setOnlyAlertOnce(true).setOngoing(true).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(openCalls)
            .addAction(Notification.Action.Builder(null,
                context.getString(if (ringing) R.string.calls_cancel_ai_answer else PlatformR.string.calls_takeover), takeOver).build())
        manager?.notify(ID, builder.build()) ?: return false
        true
    }.getOrDefault(false)

    fun handoff() {
        runCatching {
            if (!ready()) return
            manager?.notify(ID, Notification.Builder(context, CHANNEL)
                .setContentTitle(context.getString(DesignR.string.app_name)).setContentText(context.getString(R.string.calls_notification_handoff))
                .setSmallIcon(android.R.drawable.sym_action_call).setAutoCancel(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setTimeoutAfter(12_000L).build())
        }
    }

    fun clear() { runCatching { manager?.cancel(ID) } }

    /** Separate, user-dismissable call-complete notice; never reuses the live-call notification ID. */
    fun completed(callId: String, number: String?, direction: CallDirection = CallDirection.INCOMING,
                  summary: CallSummary? = null, summaryPending: Boolean = false, summaryFailed: Boolean = false) {
        postCompleted(callId, number, direction, summary, summaryPending, summaryFailed, onlyIfActive = false)
    }

    fun updateCompletedSummary(callId: String, number: String?, direction: CallDirection = CallDirection.INCOMING,
                               summary: CallSummary?, failed: Boolean) {
        postCompleted(callId, number, direction, summary, summaryPending = false, summaryFailed = failed, onlyIfActive = true)
    }

    private fun postCompleted(callId: String, number: String?, direction: CallDirection, summary: CallSummary?, summaryPending: Boolean,
                              summaryFailed: Boolean, onlyIfActive: Boolean) {
        runCatching {
        val notificationManager = manager ?: return@runCatching
        ready() // Ensure channel creation, but a disabled live-call channel must not suppress this one.
        if (!notificationManager.areNotificationsEnabled() ||
            notificationManager.getNotificationChannel(COMPLETED_CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return@runCatching
        val notificationId = completedId(callId)
        if (onlyIfActive && notificationManager.activeNotifications.none { it.id == notificationId }) return@runCatching
        val openDetail = AppLaunch.mainPage(context)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(AppIntentExtras.EXTRA_OPEN_CALLS, true)
            .putExtra(AppIntentExtras.EXTRA_CALL_HISTORY_ID, callId)
        val pending = PendingIntent.getActivity(context, callId.hashCode(), openDetail,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val title = callCompletedTitle(context, number, direction)
        val summaryText = summary?.let { callSummaryText(context, it) }
        val body = summaryText ?: when {
            summaryPending -> context.getString(R.string.calls_summary_generating)
            summaryFailed -> context.getString(R.string.calls_summary_failed)
            else -> context.getString(R.string.calls_completed_notification_text)
        }
        val publicNotification = Notification.Builder(context, COMPLETED_CHANNEL)
            .setContentTitle(context.getString(R.string.calls_completed_notification_title))
            .setContentText(context.getString(R.string.calls_completed_notification_text))
            .setSmallIcon(android.R.drawable.sym_action_call).build()
        notificationManager.notify(notificationId, Notification.Builder(context, COMPLETED_CHANNEL)
            .setContentTitle(title)
            .setContentText(body.lineSequence().firstOrNull().orEmpty())
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .setOngoing(false)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(publicNotification)
            .setContentIntent(pending)
            .build())
        }
    }

    
    fun audioCheck(callId: String) {
        runCatching {
            val notificationManager = manager ?: return@runCatching
            ready()
            fun answer(ok: Boolean): Notification.Action {
                val intent = Intent(context, CallNotificationAction::class.java).setAction(ACTION_AUDIO_CHECK)
                    .setData(Uri.fromParts(AUDIO_CHECK_SCHEME, if (ok) AUDIO_OK else AUDIO_BAD, null))
                val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
                return Notification.Action.Builder(null,
                    context.getString(if (ok) R.string.calls_audio_check_ok else R.string.calls_audio_check_bad), pending).build()
            }
            val openRecord = PendingIntent.getActivity(context, AUDIO_CHECK_ID, AppLaunch.mainPage(context)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(AppIntentExtras.EXTRA_OPEN_CALLS, true)
                .putExtra(AppIntentExtras.EXTRA_CALL_HISTORY_ID, callId),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val text = context.getString(R.string.calls_audio_check_text)
            notificationManager.notify(AUDIO_CHECK_ID, Notification.Builder(context, COMPLETED_CHANNEL)
                .setSmallIcon(android.R.drawable.sym_action_call)
                .setContentTitle(context.getString(R.string.calls_audio_check_title))
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(openRecord)
                .addAction(answer(ok = true))
                .addAction(answer(ok = false))
                .build())
        }
    }

    
    fun audioCheckAnswered(turnedOff: Boolean) {
        runCatching {
            val notificationManager = manager ?: return@runCatching
            if (!turnedOff) return@runCatching notificationManager.cancel(AUDIO_CHECK_ID)
            val text = context.getString(R.string.calls_audio_check_off, context.getString(R.string.calls_audio_title))
            notificationManager.notify(AUDIO_CHECK_ID, Notification.Builder(context, COMPLETED_CHANNEL)
                .setSmallIcon(android.R.drawable.sym_action_call)
                .setContentTitle(context.getString(R.string.calls_audio_check_title))
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .setTimeoutAfter(15_000L)
                .build())
        }
    }

    companion object {
        const val ACTION = "com.shlok.ezer.calls.TAKEOVER"
        const val ACTION_CANCEL_LOCKED_DIAL = "com.shlok.ezer.calls.CANCEL_LOCKED_DIAL"
        const val LOCKED_DIAL_SCHEME = "ezer-locked-dial"
        const val CHANNEL = "ezer_ai_calls"
        const val COMPLETED_CHANNEL = "ezer_ai_call_completed"
        const val OWNER_ASK_CHANNEL = "ezer_ai_call_owner_ask"
        const val ACTION_AUDIO_CHECK = "com.shlok.ezer.calls.AUDIO_CHECK"
        const val AUDIO_CHECK_SCHEME = "ezer-audio-check"
        const val AUDIO_OK = "ok"
        const val AUDIO_BAD = "bad"
        private const val ID = 90_117
        private const val AUDIO_CHECK_ID = 90_122
        private fun completedId(callId: String) = 91_000 + (callId.hashCode() and 0x7fffffff) % 8_000
    }
}

class CallNotificationAction : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        val uri = intent.data ?: return
        val calls = (context.applicationContext as? CallRuntime.Owner)?.calls ?: return
        if (action == CallNotifications.ACTION_AUDIO_CHECK && uri.scheme == CallNotifications.AUDIO_CHECK_SCHEME) {
            calls.answerAudioCheck(ok = uri.schemeSpecificPart == CallNotifications.AUDIO_OK)
            return
        }
        if (!((action == CallNotifications.ACTION && uri.scheme == "ezer-call") ||
                (action == CallNotifications.ACTION_CANCEL_LOCKED_DIAL && uri.scheme == CallNotifications.LOCKED_DIAL_SCHEME))) return
        val id = uri.schemeSpecificPart ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.Main).launch {
            try {
                if (action == CallNotifications.ACTION_CANCEL_LOCKED_DIAL) calls.cancelLockedDial(id)
                else calls.takeover(id)
            } finally {
                pending.finish()
            }
        }
    }
}
