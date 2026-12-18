package com.shlok.ezer.assist

import android.content.Intent
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

class EzerRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback) {
        runCatching { listener.error(SpeechRecognizer.ERROR_CLIENT) }
    }

    override fun onStopListening(listener: Callback) = Unit

    override fun onCancel(listener: Callback) = Unit
}
