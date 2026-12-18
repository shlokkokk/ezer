package com.shlok.ezer.core.cap.phone

enum class AppTempo {
    
    FAST,
    
    NORMAL,
    
    CAREFUL;

    companion object {
        
        fun of(value: String?): AppTempo = if (value == "careful") CAREFUL else NORMAL
    }
}
