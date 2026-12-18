package com.shlok.ezer.core.remote

import com.shlok.ezer.core.workspace.AtomicFiles
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

class ClientHolds(private val file: File? = null) {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = MapSerializer(String.serializer(), Long.serializer())
    private val gaveUpAfter: MutableMap<String, Long> by lazy {
        file?.takeIf { it.isFile }?.let { runCatching { json.decodeFromString(serializer, it.readText()).toMutableMap() }.getOrNull() } ?: mutableMapOf()
    }

    
    @Synchronized fun holdMs(key: String): Long = gaveUpAfter[key]?.let { minOf(START_MS, it * 3 / 4) } ?: START_MS

    
    @Synchronized fun gaveUp(key: String, afterMs: Long) {
        if (afterMs <= 0) return
        gaveUpAfter[key] = afterMs
        val f = file ?: return
        try {
            f.parentFile?.mkdirs()
            AtomicFiles.write(f, json.encodeToString(serializer, gaveUpAfter), durable = false)
        } catch (_: IOException) {
        }
    }

    companion object {
        
        const val START_MS = 20_000L
    }
}
