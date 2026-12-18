package com.shlok.ezer.voice

class Restarts {
    sealed interface Decision {
        data class Restart(val delayMs: Long) : Decision
        data object GiveUp : Decision
    }

    private var quick = 0
    private var last = Long.MIN_VALUE

    
    fun onEmpty(now: Long): Decision {
        quick = if (last != Long.MIN_VALUE && now - last <= WINDOW_MS) quick + 1 else 1
        last = now
        return when {
            quick > MAX_QUICK -> Decision.GiveUp
            quick > QUICK -> Decision.Restart(BACKOFF_MS)
            else -> Decision.Restart(0)
        }
    }

    
    fun onSpeech() {
        quick = 0
        last = Long.MIN_VALUE
    }

    companion object {
        
        const val WINDOW_MS = 2_000L
        
        const val QUICK = 3
        
        const val MAX_QUICK = 8
        const val BACKOFF_MS = 250L
    }
}
