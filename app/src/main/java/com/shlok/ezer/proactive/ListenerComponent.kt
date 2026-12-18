package com.shlok.ezer.proactive

import com.shlok.ezer.diag.EzerLog
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

object ListenerComponent {
    private const val TAG = "EzerProactive"

    fun of(context: Context): ComponentName = ComponentName(context.applicationContext, NoticeListenerService::class.java)

    
    fun enable(context: Context) {
        val component = of(context)
        val pm = context.applicationContext.packageManager
        runCatching {
            if (pm.getComponentEnabledSetting(component) != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                pm.setComponentEnabledSetting(component, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            }
        }.onFailure { EzerLog.w(TAG, "cannot enable the notification listener", it) }
    }
}
