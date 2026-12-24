package com.shlok.ezer.settings

import com.shlok.ezer.diag.EzerLog
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.platform.enterForeground
import com.shlok.ezer.contracts.TaskNotificationChannels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.data
import com.shlok.ezer.strings.design

class ChatGptSignInService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val signIns get() = ChatGptSignIns.of(application)
    private var watch: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        (applicationContext as? TaskNotificationChannels.Owner)?.ensureTaskChannels()
        val foreground = enterForeground(
            NOTIFICATION_ID,
            onFailure = { EzerLog.w(TAG, "sign-in service could not enter the foreground", it) },
        ) { notification() }
        if (intent?.action == ACTION_CANCEL) signIns.cancel()
        if (!foreground) {
            stopSelf()
            return START_NOT_STICKY
        }
        watch?.cancel()
        watch = scope.launch {
            signIns.running.first { !it }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val cancel = PendingIntent.getService(this, 1, Intent(this, ChatGptSignInService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, TaskNotificationChannels.CHANNEL_PROGRESS)
            .setSmallIcon(DesignR.drawable.ic_notification)
            .setContentTitle(signIns.noticeTitle ?: S.data.chatgptSigninNotifTitle)
            .setContentText(signIns.noticeBody ?: S.data.chatgptSigninNotifBody)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(
                packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
                    PendingIntent.getActivity(this, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                },
            )
            .addAction(Notification.Action.Builder(null, S.design.cancel, cancel).build())
            .build()
    }

    companion object {
        private const val TAG = "EzerChatGpt"
        private const val ACTION_CANCEL = "com.shlok.ezer.chatgpt.CANCEL_SIGN_IN"
        
        internal const val NOTIFICATION_ID = 30_002

        
        fun start(context: Context) {
            context.startForegroundService(Intent(context, ChatGptSignInService::class.java))
        }
    }
}
