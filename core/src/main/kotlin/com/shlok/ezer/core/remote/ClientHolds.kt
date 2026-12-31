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
        val before = limits[key]
        // Twice at about the same time is the client itself, so trying a longer wait gets rare. Anything else may be the user who pressed stop.
        val again = before != null && afterMs in before.gaveUpMs * 3 / 4..before.gaveUpMs * 5 / 4
        limits[key] = Limit(afterMs, if (again) minOf(before!!.needed * 8, 64) else 1)
        gaveUpAfter[key] = afterMs
        save()
    }

    /** The client waited [ms] and was still there. After enough full waits it is held a little longer. */
    @Synchronized fun waited(key: String, ms: Long) {
        val learned = gaveUpAfter[key] ?: return
        if (ms < holdMs(key) * 9 / 10) return
        val limit = limits.getOrPut(key) { Limit(learned, 1) }
        if (ms > limit.gaveUpMs) limit.needed = 1
        if (++limit.waits < limit.needed) return
        limit.waits = 0
        val next = learned + maxOf(learned / 2, 1_000)
        if (next * 3 / 4 >= START_MS) gaveUpAfter.remove(key) else gaveUpAfter[key] = next
        save()
    }

    private class Limit(val gaveUpMs: Long, var needed: Int, var waits: Int = 0)
    private val limits = HashMap<String, Limit>()

    private fun save() {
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
