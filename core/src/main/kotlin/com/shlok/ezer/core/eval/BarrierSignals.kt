package com.shlok.ezer.core.eval

object BarrierSignals {
    private val SIGNALS = mapOf(
        "login" to listOf(
            "get code", "send code", "verification code", "enter password", "enter your password",
            "sign in with phone", "scan to log in", "log in again", "sign in to continue", "log in to view", "sign in", "log in",
        ),
        "captcha" to listOf("security check", "slide to verify", "drag the slider", "complete the verification", "captcha", "verify you are human", "not a robot"),
    )

    
    fun shows(kind: String, texts: List<String>): Boolean {
        val words = SIGNALS[kind] ?: return false
        val text = texts.joinToString("\n").lowercase()
        return words.any { it in text }
    }
}
