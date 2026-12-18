package com.shlok.ezer.cap.phone.shell

import com.shlok.ezer.diag.EzerLog
import java.lang.reflect.Method

internal object DisplayWake {
    
    const val WAKE_REASON_APPLICATION = 2
    private const val TAG = "EzerShell"

    private val SIGNATURE = arrayOf<Class<*>>(Long::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!,
        String::class.java, String::class.java, Int::class.javaPrimitiveType!!)

    
    fun method(cls: Class<*>): Method? = cls.methods.firstOrNull {
        it.name == "wakeUpWithDisplayId" && it.parameterTypes.contentEquals(SIGNATURE)
    }

    
    fun wakeMain(perDisplay: () -> Boolean, mainOn: () -> Boolean, legacy: () -> Boolean,
        sleep: (Long) -> Unit, settleMs: Long = MAIN_SETTLE_MS, pollMs: Long = MAIN_POLL_MS): Boolean {
        if (perDisplay()) {
            var waited = 0L
            while (true) {
                if (mainOn()) return true
                if (waited >= settleMs) break
                sleep(pollMs); waited += pollMs
            }
        }
        return legacy()
    }

    const val MAIN_SETTLE_MS = 400L
    const val MAIN_POLL_MS = 50L

    
    fun wake(power: Any?, method: Method?, opPackageName: String, now: Long, displayId: Int): Boolean {
        if (power == null || method == null) return false
        return try {
            method.invoke(power, now, WAKE_REASON_APPLICATION, "ezer:wake", opPackageName, displayId)
            true
        } catch (t: Throwable) {
            EzerLog.w(TAG, "wakeUpWithDisplayId($displayId) failed", t)
            false
        }
    }
}
