package com.shlok.ezer.setup

import com.shlok.ezer.cap.phone.setup.BootRestoreHandler
import com.shlok.ezer.task.TriggerRuntime
import android.content.Context
import android.content.Intent
import android.app.AlarmManager

class BootRestoreReceiver : BootRestoreHandler() {
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val restart = isRestart(intent.action)
        if (restart || intent.action == Intent.ACTION_TIME_CHANGED ||
            intent.action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED ||
            intent.action == Intent.ACTION_TIMEZONE_CHANGED) TriggerRuntime.rearm(context)
        if (intent.action == Intent.ACTION_TIMEZONE_CHANGED) TriggerRuntime.syncTimeZone(context)
        if (restart && !com.shlok.ezer.diag.CrashGuard.crashLoop) (context.applicationContext as com.shlok.ezer.EzerApp).mcp.ensureRunning()
        if (restart) {
            val access = com.shlok.ezer.calls.CallTelecomAccess(context.applicationContext)
            if (access.preparedOnEarlierBoot() || access.ready()) (context.applicationContext as com.shlok.ezer.EzerApp).calls
        }
    }
}
