package com.shlok.ezer.core.cap.audio

import com.shlok.ezer.core.model.SavedAudio
import com.shlok.ezer.core.model.StoredAudio
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.TtsRequest
import com.shlok.ezer.core.model.TtsResponse

interface AudioPort {
    val modelName: String
    val capabilities: TtsCapabilities

    
    suspend fun synthesize(request: TtsRequest): TtsResponse

    
    suspend fun store(response: TtsResponse, nameHint: String?, text: String): StoredAudio

    
    suspend fun saveToMusic(path: String, name: String?): SavedAudio

    
    suspend fun speak(request: TtsRequest)
}
