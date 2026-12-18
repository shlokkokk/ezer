package com.shlok.ezer.voice

class SpeechEndDetector(
    private val speechLevel: Float = SPEECH_LEVEL,
    private val quietLevel: Float = QUIET_LEVEL,
    private val silenceMs: Long = SILENCE_MS,
    private val noSpeechMs: Long = NO_SPEECH_MS,
) {
    private var startedAt = -1L
    private var heard = false
    private var quietSince = -1L

    
    fun onLevel(level: Float, now: Long): Boolean {
        if (startedAt < 0) startedAt = now
        if (level >= speechLevel) {
            heard = true
            quietSince = -1L
            return false
        }
        if (!heard) return now - startedAt >= noSpeechMs
        if (level >= quietLevel) {
            quietSince = -1L
            return false
        }
        if (quietSince < 0) quietSince = now
        return now - quietSince >= silenceMs
    }

    companion object {
        const val SPEECH_LEVEL = 0.08f
        const val QUIET_LEVEL = 0.05f
        const val SILENCE_MS = 1_500L
        const val NO_SPEECH_MS = 8_000L
    }
}
