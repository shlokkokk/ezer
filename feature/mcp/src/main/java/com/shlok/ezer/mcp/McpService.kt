package com.shlok.ezer.mcp

import com.shlok.ezer.diag.EzerLog
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.shlok.ezer.feature.mcp.R
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.platform.enterForeground
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.task.TaskService

class McpService : Service() {
    private val runtime get() = McpRuntime.of(application)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        TaskService.ensureChannels(this)
        val applied = runCatching { McpModes.apply(intent?.action, runtime.settings, runtime.usb, runtime.relaySettings, runtime.tailscaleSettings) }
            .onFailure { EzerLog.w("EzerMcp", "could not update computer access settings", it) }.isSuccess
        val foreground = enterForeground(
            NOTIFICATION_ID,
            onFailure = { EzerLog.w("EzerMcp", "computer access service could not enter the foreground", it) },
        ) { notification() }
        val ready = foreground && applied && runCatching { runtime.sync() }
            .onFailure { EzerLog.w("EzerMcp", "could not start computer access", it) }.getOrDefault(false)
        if (!ready) {
            runtime.stopServer()
            runtime.usb.unpublish()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        runtime.stopServer()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val port = runtime.settings.port
        val body = when {
            runtime.remoteOn -> R.string.relay_notif_body
            runtime.settings.enabled.value && runtime.usb.enabled.value -> R.string.mcp_notif_body_both
            runtime.usb.enabled.value -> R.string.mcp_notif_body_usb
            else -> R.string.mcp_notif_body
        }
        val open = TaskService.openApp(this)
        val off = PendingIntent.getService(this, 1, Intent(this, McpService::class.java).setAction(McpModes.ACTION_TURN_OFF),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, TaskService.CHANNEL_COMPUTER)
            .setSmallIcon(DesignR.drawable.ic_notification)
            .setContentTitle(tr(R.string.mcp_notif_title))
            .setContentText(tr(body, port))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, tr(R.string.mcp_turn_off), off).build())
            .build()
    }

    companion object {
        
        private const val NOTIFICATION_ID = 30_001
    }
}
