package com.shlok.ezer.settings.ui.language

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings
import com.shlok.ezer.task.TaskService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Keeps the app awake while [TranslationWork] runs, and shows how far it is. The work itself does not need it. */
class TranslationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watcher: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, S.settings.packTranslating, NotificationManager.IMPORTANCE_LOW))
        val work = TranslationWork.of(this)
        try {
            startForeground(ID, notification(work.state.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (e: IllegalStateException) {
            EzerLog.w(TAG, "translating without a notification", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (watcher?.isActive == true) return START_NOT_STICKY
        watcher = scope.launch {
            work.state.collect { state ->
                if (state?.running == true) manager.notify(ID, notification(state)) else leave()
            }
        }
        return START_NOT_STICKY
    }

    /** Android gives this kind of service six hours a day, and ends the app when it does not leave then. */
    override fun onTimeout(startId: Int, fgsType: Int) = leave()

    private fun leave() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(state: TranslationState?): Notification = Notification.Builder(this, CHANNEL)
        .setSmallIcon(DesignR.drawable.ic_notification)
        .setContentTitle(S.settings.packTranslating)
        .apply {
            if (state != null) setContentText(languageName(state.tag))
            if (state != null && state.total > 0) setProgress(state.total, state.done, false) else setProgress(0, 0, true)
        }
        .setContentIntent(PendingIntent.getActivity(this, ID, TaskService.openAppIntent(this), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .build()

    companion object {
        private const val TAG = "EzerLanguage"
        private const val CHANNEL = "translation"
        private const val ID = 30_008

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, TranslationService::class.java))
            } catch (e: IllegalStateException) {
                // The app went to the background in this moment.
                EzerLog.w(TAG, "translating without a notification", e)
            }
        }
    }
}
