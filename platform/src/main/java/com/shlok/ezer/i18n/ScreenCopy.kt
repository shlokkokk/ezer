package com.shlok.ezer.i18n

import com.shlok.ezer.platform.R
import com.shlok.ezer.core.screen.user.UserScreen
import java.time.ZoneId

object ScreenCopy {
    val TAG: String get() = tr(R.string.screen_tag)
    val BLOCKED: String get() = tr(R.string.screen_blocked)
    val CAMERA: String get() = tr(R.string.screen_camera)
    val REMOVE: String get() = tr(R.string.screen_remove)
    val SEND_SCREEN: String get() = tr(R.string.screen_send)

    fun clock(at: Long, zone: ZoneId = ZoneId.systemDefault()): String = ClockFormat.clock(at, zone)

    
    fun tag(screen: UserScreen): String = "$TAG · ${screen.app} · ${clock(screen.takenAt)}"

    
    fun detail(screen: UserScreen): String = "${screen.app} · ${clock(screen.takenAt)}"

    
    fun plain(raw: String): String = TaskUiCopy.plainGoal(raw) { TAG }
}
