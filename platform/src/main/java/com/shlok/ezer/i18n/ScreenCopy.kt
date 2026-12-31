package com.shlok.ezer.i18n

import com.shlok.ezer.core.engine.screen.user.UserScreen
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.platform
import java.time.ZoneId

object ScreenCopy {
    val TAG: String get() = S.platform.screenTag
    val BLOCKED: String get() = S.platform.screenBlocked
    val CAMERA: String get() = S.platform.screenCamera
    val REMOVE: String get() = S.platform.screenRemove
    val SEND_SCREEN: String get() = S.platform.screenSend

    fun clock(at: Long, zone: ZoneId = ZoneId.systemDefault()): String = ClockFormat.clock(at, zone)

    
    fun tag(screen: UserScreen): String = "$TAG · ${screen.app} · ${clock(screen.takenAt)}"

    
    fun detail(screen: UserScreen): String = "${screen.app} · ${clock(screen.takenAt)}"

    
    fun plain(raw: String): String = TaskUiCopy.plainGoal(raw) { TAG }
}
