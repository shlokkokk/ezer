package com.shlok.ezer.i18n

import com.shlok.ezer.core.engine.web.KeptPageClose
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.platform

object KeptPageCopy {
    
    fun duration(ms: Long): String {
        val minutes = ((ms.coerceAtLeast(0) + 59_999) / 60_000).coerceAtLeast(1)
        val h = (minutes / 60).toInt()
        val m = (minutes % 60).toInt()
        return when {
            h == 0 -> S.platform.keptM(minutes = m)
            m == 0 -> S.platform.keptH(hours = h)
            else -> S.platform.keptHm(hours = h, minutes = m)
        }
    }

    
    fun closesIn(ms: Long): String = duration(ms)

    
    fun reason(wire: String?): String = when (KeptPageClose.of(wire)) {
        KeptPageClose.Expired -> S.platform.keptReasonExpired
        KeptPageClose.Memory -> S.platform.keptReasonMemory
        KeptPageClose.Crashed -> S.platform.keptReasonCrashed
        KeptPageClose.User -> S.platform.keptReasonUser
        KeptPageClose.Replaced -> S.platform.keptReasonReplaced
        KeptPageClose.AppExit, null -> S.platform.keptReasonAppExit
    }

    
    fun closedNote(wire: String?): String = if (KeptPageClose.of(wire) == null) S.platform.keptClosedPlain else S.platform.keptClosedNote(reason = reason(wire))
}
