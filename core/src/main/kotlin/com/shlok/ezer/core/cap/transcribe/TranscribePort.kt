package com.shlok.ezer.core.cap.transcribe

interface TranscribePort {
    
    suspend fun transcribe(path: String, language: String?): Transcript
}

class Transcript(val text: String, val language: String? = null)

sealed class TranscribeError(message: String) : Exception(message) {
    class Unsupported(message: String) : TranscribeError(message)
    class TooLarge(val bytes: Long) : TranscribeError("audio is too large")
    class BadAudio(message: String) : TranscribeError(message)
}
