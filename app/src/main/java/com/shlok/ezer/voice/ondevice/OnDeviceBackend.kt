package com.shlok.ezer.voice.ondevice

import java.io.File

interface OnDeviceSttBackend {
    
    val id: String

    
    fun supports(family: String): Boolean

    
    fun abiSupported(): Boolean

    
    fun load(pack: InstalledVoicePack, options: EngineOptions): OnDeviceSttEngine
}

interface OnDeviceSttEngine : AutoCloseable {
    
    suspend fun transcribe(pcm: ShortArray, language: String?): String
}

data class EngineOptions(val threads: Int) {
    companion object {
        
        fun default() = EngineOptions(minOf(Runtime.getRuntime().availableProcessors(), 4))
    }
}

data class InstalledVoicePack(val entry: VoicePackEntry, val dir: File) {
    
    fun file(role: String): File {
        val f = entry.files.firstOrNull { it.role == role }
            ?: throw OnDeviceSttException(OnDeviceSttException.Kind.Missing, "voice pack ${entry.id} has no '$role' file")
        return File(dir, f.name)
    }
}

class OnDeviceSttException(val kind: Kind, message: String, cause: Throwable? = null) : Exception(message, cause) {
    
    enum class Kind { Missing, Corrupt, OutOfMemory, Timeout, Unsupported, Failed }
}

class OnDeviceBackends(private val backends: List<OnDeviceSttBackend> = listOf(SherpaOnnxBackend())) {
    fun find(id: String): OnDeviceSttBackend? = backends.firstOrNull { it.id == id }

    
    fun supports(backend: String, family: String): Boolean = find(backend)?.supports(family) == true
}
