package com.shlok.ezer.core.engine.safety.gate

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Remembers people/app pairs the owner chose not to be asked about again (section 4.4).
 *
 * File format (`approval/trust.json`): compatible with missing `version`, defaults omitted,
 * unknown keys ignored, atomic write via temp file + rename.
 */
class EarnedTrust(
    private val file: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    @Serializable
    data class Entry(
        val app: String,
        val to: String,
        val yes: Int = 0,
        val lastYesMs: Long = 0,
        val chat: String = "",
        val until: Long = 0,
        val refusedUntil: Long = 0,
    )

    @Serializable
    private data class Saved(
        val version: Int = 1,
        val entries: List<Entry> = emptyList(),
    )

    private val lock: Any = FILE_LOCKS.computeIfAbsent(file.canonicalPath) { Any() }
    private val tick = MutableStateFlow(0L)

    fun trusted(): List<Entry> = synchronized(lock) {
        val t = now()
        read().entries.filter { it.until > t && it.lastYesMs <= t }.sortedByDescending { it.lastYesMs }
    }

    fun changes(): Flow<List<Entry>> = tick.map { trusted() }

    fun covers(req: ConfirmationRequest): Boolean {
        if (!eligible(req)) return false
        val t = now()
        return synchronized(lock) {
            read().entries.any { e ->
                matches(e, req) && e.until > t && e.lastYesMs <= t
            }
        }
    }

    fun yes(req: ConfirmationRequest, chat: String) {
        if (!eligible(req)) return
        val t = now()
        synchronized(lock) {
            val list = read().entries.toMutableList()
            val idx = list.indexOfFirst { matches(it, req) }
            val updated = if (idx >= 0) {
                val cur = list.removeAt(idx)
                val stale = cur.lastYesMs > t || t - cur.lastYesMs > RESET_AFTER_MS
                val count = if (stale) 1 else cur.yes + 1
                cur.copy(yes = count, lastYesMs = t, chat = chat)
            } else {
                Entry(app = req.app, to = req.target.trim(), yes = 1, lastYesMs = t, chat = chat)
            }
            list.add(0, updated)
            write(list)
        }
    }

    fun no(req: ConfirmationRequest) {
        if (req.app.isBlank() || req.target.isBlank()) return
        synchronized(lock) {
            val list = read().entries.filterNot { matches(it, req) }
            write(list)
        }
    }

    fun offer(chat: String): Entry? = synchronized(lock) {
        val t = now()
        read().entries.firstOrNull { e ->
            e.chat == chat && e.yes >= ENOUGH && e.until <= t && e.refusedUntil <= t &&
                e.lastYesMs <= t && t - e.lastYesMs <= OFFER_WINDOW_MS
        }
    }

    fun accept(entry: Entry) = synchronized(lock) {
        val t = now()
        val list = read().entries.toMutableList()
        val idx = list.indexOfFirst { it.app == entry.app && normTo(it.to) == normTo(entry.to) }
        val updated = entry.copy(until = t + LASTS, lastYesMs = t, refusedUntil = 0)
        if (idx >= 0) list.removeAt(idx)
        list.add(0, updated)
        write(list)
    }

    fun refuse(entry: Entry) = synchronized(lock) {
        val t = now()
        val list = read().entries.toMutableList()
        val idx = list.indexOfFirst { it.app == entry.app && normTo(it.to) == normTo(entry.to) }
        val updated = entry.copy(refusedUntil = t + LASTS, until = 0)
        if (idx >= 0) list.removeAt(idx)
        list.add(0, updated)
        write(list)
    }

    fun forget(app: String, to: String) = synchronized(lock) {
        val list = read().entries.filterNot { it.app == app && normTo(it.to) == normTo(to) }
        write(list)
    }

    private fun read(): Saved {
        if (!file.exists()) return Saved()
        return runCatching { JSON.decodeFromString<Saved>(file.readText(Charsets.UTF_8)) }
            .getOrElse { Saved() }
    }

    private fun write(entries: List<Entry>) {
        val capped = entries.take(MAX_ENTRIES)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        val bytes = JSON.encodeToString(Saved(version = 1, entries = capped)).toByteArray(Charsets.UTF_8)
        java.io.FileOutputStream(tmp).use { fos ->
            fos.write(bytes)
            fos.flush()
            fos.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            java.io.FileOutputStream(file).use { fos ->
                fos.write(bytes)
                fos.flush()
                fos.fd.sync()
            }
            tmp.delete()
        }
        tick.value = tick.value + 1
    }

    private fun eligible(req: ConfirmationRequest): Boolean =
        req.action == IrrevAction.send && !req.spends && req.app.isNotBlank() &&
            req.target.isNotBlank() && req.people.isEmpty()

    private fun matches(e: Entry, req: ConfirmationRequest): Boolean =
        e.app == req.app && normTo(e.to) == normTo(req.target)

    private fun normTo(s: String): String = s.trim().replace(WS, " ")

    companion object {
        const val ENOUGH: Int = 3
        const val LASTS: Long = 90L * 24 * 60 * 60_000L
        private const val OFFER_WINDOW_MS: Long = 24L * 60 * 60_000L
        private const val RESET_AFTER_MS: Long = 60L * 24 * 60 * 60_000L
        private const val MAX_ENTRIES: Int = 300
        private val WS = Regex("\\s+")
        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }
        private val FILE_LOCKS = ConcurrentHashMap<String, Any>()
    }
}

/** Per-task wrapper that counts at most one yes per (app, target) per task. */
class TaskTrust(private val trust: EarnedTrust, private val chat: String) {
    private val counted = mutableSetOf<Pair<String, String>>()

    fun covers(req: ConfirmationRequest): Boolean = trust.covers(req)

    @Synchronized
    fun answered(req: ConfirmationRequest, yes: Boolean) {
        if (!yes) {
            trust.no(req)
            return
        }
        val key = req.app to req.target.trim()
        if (counted.add(key)) {
            trust.yes(req, chat)
        }
    }
}
