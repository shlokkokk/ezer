package com.shlok.ezer.proactive

object ListenerReconnect {
    
    const val WAIT_MS = 3_000L
    
    const val SDK_BY_NAME = 34

    enum class Step {
        
        None,
        
        Reregister,
    }

    fun next(watching: Boolean, locked: Boolean, connected: Boolean, authorized: Boolean, sdk: Int): Step =
        if (watching && !locked && !connected && authorized && sdk >= SDK_BY_NAME) Step.Reregister else Step.None
}
