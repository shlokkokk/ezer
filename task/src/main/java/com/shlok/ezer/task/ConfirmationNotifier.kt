package com.shlok.ezer.task

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.shlok.ezer.platform.AppLabels
import android.net.Uri
import android.os.Build
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.task.alertQuietly
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine

typealias ConfirmationCopy = com.shlok.ezer.i18n.ConfirmationUiCopy

object ConfirmationNotifier {
    
    const val EXTRA_REQUEST = "confirmation_request"

    
    fun requestKey(state: TaskState.WaitingConfirmation): Int = System.identityHashCode(state)

    
    fun intentData(key: Int, approve: Boolean, forTask: Boolean = false) =
        "ezer-confirm://request/$key/" + if (!approve) "decline" else if (forTask) "approve-task" else "approve"

    fun build(
        context: Context, channel: String, state: TaskState.WaitingConfirmation, service: Class<*>, approveAction: String, declineAction: String,
        contentIntent: PendingIntent,
        
        codeOffset: Int = 0,
        runExtra: Pair<String, String>? = null,
        
        quiet: Boolean = false,
        
        approveTaskAction: String? = null,
    ): Notification {
        val r = state.request
        val key = requestKey(state)
        val app = state.copyName ?: AppLabels.label(context, r.app)
        fun button(title: String, action: String, approve: Boolean, code: Int, forTask: Boolean = false): Notification.Action {
            val pi = PendingIntent.getService(
                context, code + codeOffset,
                Intent(context, service).setAction(action).setData(Uri.parse(intentData(key, approve, forTask))).putExtra(EXTRA_REQUEST, key)
                    .apply { runExtra?.let { (k, v) -> putExtra(k, v) } },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
            )
            return Notification.Action.Builder(null, title, pi).apply {
                if (approve && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setAuthenticationRequired(true)
            }.build()
        }
        val public = Notification.Builder(context, channel)
            .setSmallIcon(DesignR.drawable.ic_notification)
            .setContentTitle(ConfirmationCopy.title(r))
            .setContentText(S.taskEngine.confirmationLockedHint)
            .build()
        return Notification.Builder(context, channel)
            .setSmallIcon(DesignR.drawable.ic_notification)
            .setContentTitle(ConfirmationCopy.title(r))
            .setContentText(ConfirmationCopy.body(r, app))
            .setStyle(Notification.BigTextStyle().bigText(ConfirmationCopy.detail(r, app)))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentIntent)
            .addAction(button(S.taskEngine.actionApprove, approveAction, true, 20))
            .apply { if (state.taskWide && approveTaskAction != null) addAction(button(S.taskEngine.confirmAllowTask, approveTaskAction, true, 22, forTask = true)) }
            .addAction(button(S.taskEngine.actionDecline, declineAction, false, 21))
            .apply { if (quiet) alertQuietly() }
            .build()
    }
}
