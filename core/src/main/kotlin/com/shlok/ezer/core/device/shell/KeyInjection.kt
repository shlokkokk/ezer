package com.shlok.ezer.core.device.shell

object KeyInjection {
    
    const val UNKNOWN = 0
    
    const val OK = 1
    
    const val DENIED = 2
    
    const val NOT_GRANTED = 3

    
    fun diagnostics(state: Int?): String = when (state) {
        null -> "unknown (helper not connected)"
        OK -> "ok"
        DENIED -> "DENIED by Android (helper lacks INJECT_EVENTS; a Developer options security switch is off)"
        NOT_GRANTED -> "not tried yet; helper lacks INJECT_EVENTS (key presses will likely be refused)"
        else -> "not tried yet"
    }
}
