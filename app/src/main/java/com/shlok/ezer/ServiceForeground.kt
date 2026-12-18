package com.shlok.ezer

import android.app.Notification
import android.app.Service
import android.os.Build
import android.content.pm.ServiceInfo

internal inline fun Service.enterForeground(
    id: Int,
    type: Int = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
    typeSince: Int = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
    onFailure: (Throwable) -> Unit = {},
    notification: () -> Notification,
): Boolean = runCatching {
    val shown = notification()
    if (Build.VERSION.SDK_INT >= typeSince) startForeground(id, shown, type) else startForeground(id, shown)
}.onFailure(onFailure).isSuccess
