package com.shlok.ezer.mcp

import com.shlok.ezer.diag.EzerLog
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.platform.enterForeground
import com.shlok.ezer.task.TaskService
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.mcp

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
            runtime.remoteOn -> S.mcp.relayNotifBody
            runtime.settings.enabled.value && runtime.usb.enabled.value -> S.mcp.notifBodyBoth(port = port.toString())
            runtime.usb.enabled.value -> S.mcp.notifBodyUsb(port = port.toString())
            else -> S.mcp.notifBody(port = port.toString())
        }
        val open = TaskService.openApp(this)
        val off = PendingIntent.getService(this, 1, Intent(this, McpService::class.java).setAction(McpModes.ACTION_TURN_OFF),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, TaskService.CHANNEL_COMPUTER)
            .setSmallIcon(DesignR.drawable.ic_notification)
            .setContentTitle(S.mcp.notifTitle)
            .setContentText(body)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, S.mcp.turnOff, off).build())
            .build()
    }

    companion object {
        
        private const val NOTIFICATION_ID = 30_001
    }
}
