package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.engine.workspace.FileSaver
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

import java.io.File
import java.io.IOException

class ClientHolds(private val file: File? = null) {
    private data class Limit(val gaveUpMs: Long, var needed: Int = 1, var waits: Int = 0)

    private val json = Json { ignoreUnknownKeys = true }
    private val limits = HashMap<String, Limit>()
    private val gaveUpAfter = object : LinkedHashMap<String, Long>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean {
            if (size > MAX_ENTRIES) {
                eldest?.key?.let { limits.remove(it) }
                return true
            }
            return false
        }
    }

    init {
        if (file != null && file.isFile) {
            try {
                val loaded = json.decodeFromString<Map<String, Long>>(file.readText())
                for ((k, v) in loaded) {
                    if (v > 0L) gaveUpAfter[k] = v
                }
            } catch (_: Exception) {
            }
        }
    }

    @Synchronized
    fun holdMs(key: String): Long {
        val after = gaveUpAfter[key] ?: return START_MS
        return minOf(START_MS, after * 3L / 4L)
    }

    @Synchronized
    fun gaveUp(key: String, afterMs: Long) {
        if (afterMs <= 0L) return
        val prev = limits[key]
        val needed = if (prev != null && afterMs * 4L >= prev.gaveUpMs * 3L && afterMs * 4L <= prev.gaveUpMs * 5L) {
            minOf(prev.needed * 8, MAX_NEEDED)
        } else {
            1
        }
        limits[key] = Limit(afterMs, needed = needed, waits = 0)
        gaveUpAfter[key] = afterMs
        persist()
    }

    @Synchronized
    fun waited(key: String, ms: Long) {
        val learned = gaveUpAfter[key] ?: return
        val target = holdMs(key)
        if (ms * 10L < target * 9L) return
        val lim = limits.getOrPut(key) { Limit(learned) }
        if (ms > lim.gaveUpMs) lim.needed = 1
        lim.waits++
        if (lim.waits < lim.needed) return
        val next = learned + maxOf(learned / 2L, 1_000L)
        if (next * 3L / 4L >= START_MS) {
            gaveUpAfter.remove(key)
        } else {
            gaveUpAfter[key] = next
            limits[key] = Limit(lim.gaveUpMs, needed = lim.needed, waits = 0)
        }
        persist()
    }

    private fun persist() {
        val f = file ?: return
        try {
            f.parentFile?.mkdirs()
            FileSaver.write(f, json.encodeToString(gaveUpAfter.toMap()).toByteArray(Charsets.UTF_8), durable = false)
        } catch (_: IOException) {
            // Learned again after a restart.
        }
    }

    companion object {
        const val START_MS = 20_000L
        private const val MAX_NEEDED = 64
        private const val MAX_ENTRIES = 256
    }
}
