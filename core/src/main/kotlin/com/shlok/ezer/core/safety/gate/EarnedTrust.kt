package com.shlok.ezer.core.safety.gate

import com.shlok.ezer.core.workspace.AtomicFiles
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Whom Ezer may write to without asking each time, although "Ask first" is on. Only the owner gives it, for one person in one app, after
 * they said yes to that person in several tasks. It ends by itself. It covers messages in a chat and nothing else: no mail, no post, no
 * deletion, no call and never anything that is paid.
 *
 * [file] is never part of a backup, so another phone starts with asking.
 */
class EarnedTrust(private val file: File, private val now: () -> Long = System::currentTimeMillis) {
    /** [until] is 0 while the owner is still asked. [refused]: they want to keep being asked, up to that time. */
    @Serializable
    data class Entry(
        val app: String, val to: String, val yes: Int = 0, val lastYesMs: Long = 0, val chat: String = "", val until: Long = 0, val refusedUntil: Long = 0,
    )

    @Serializable private data class Saved(val version: Int = 1, val entries: List<Entry> = emptyList())

    /** A file that cannot be read means asking. */
    private fun read(): List<Entry> = runCatching { JSON.decodeFromString(Saved.serializer(), file.readText()).entries }.getOrDefault(emptyList())

    fun trusted(): List<Entry> = synchronized(LOCK) { read() }.filter { it.running() }.sortedByDescending { it.until }

    fun changes(): Flow<List<Entry>> = CHANGED.map { trusted() }

    fun covers(req: ConfirmationRequest): Boolean = fits(req) && trusted().any { it.isFor(req.app, req.target) }

    /** Yeses count once per task: a task with ten messages to Sam is one reason, not ten. */
    fun yes(req: ConfirmationRequest, chat: String) {
        if (fits(req)) change(req.app, req.target) { it.copy(yes = if (now() - it.lastYesMs > FORGOTTEN) 1 else it.yes + 1, lastYesMs = now(), chat = chat) }
    }

    /** One no, and it starts from the beginning. */
    fun no(req: ConfirmationRequest) { if (fits(req)) forget(req.app, req.target) }

    /** Something to ask the owner in this [chat], when they said yes often enough and lately. */
    fun offer(chat: String): Entry? = synchronized(LOCK) { read() }.filter {
        it.chat == chat && it.yes >= ENOUGH && !it.running() && it.refusedUntil <= now() && now() - it.lastYesMs in 0..OFFERED
    }.maxByOrNull { it.lastYesMs }

    fun accept(entry: Entry) = change(entry.app, entry.to) { it.copy(yes = 0, until = now() + LASTS, refusedUntil = 0) }

    fun refuse(entry: Entry) = change(entry.app, entry.to) { it.copy(yes = 0, refusedUntil = now() + LASTS) }

    fun forget(app: String, to: String) = save { old -> old.filterNot { it.isFor(app, to) } }

    private fun change(app: String, to: String, how: (Entry) -> Entry) = save { old ->
        listOf(how(old.firstOrNull { it.isFor(app, to) } ?: Entry(app, to))) + old.filterNot { it.isFor(app, to) }
    }

    private fun save(how: (List<Entry>) -> List<Entry>): Unit = synchronized(LOCK) {
        file.parentFile?.mkdirs()
        AtomicFiles.write(file, JSON.encodeToString(Saved.serializer(), Saved(entries = how(read()).take(MOST))), durable = true)
        CHANGED.value += 1
    }

    /** A clock that was set back does not make it last longer. */
    private fun Entry.running() = until - now() in 1..LASTS

    /** The name as a whole. "Sam" says nothing about "Sam Work". */
    private fun Entry.isFor(app: String, to: String) = this.app == app && words(this.to) == words(to)

    private fun words(s: String) = s.trim().replace(SPACES, " ")

    private fun fits(req: ConfirmationRequest) = req.action == IrrevAction.send && !req.spends && req.people.isEmpty() && req.app.isNotBlank() && req.target.isNotBlank()

    companion object {
        const val ENOUGH = 3
        private const val DAY = 24 * 60 * 60_000L
        const val LASTS = 90 * DAY
        private const val FORGOTTEN = 60 * DAY
        private const val OFFERED = DAY
        private const val MOST = 300
        private val SPACES = Regex("\\s+")
        private val LOCK = Any()
        private val CHANGED = MutableStateFlow(0)
        private val JSON = Json { ignoreUnknownKeys = true }
    }
}

/** [EarnedTrust] as one task sees it. */
class TaskTrust(private val trust: EarnedTrust, private val chat: String) {
    private val counted = mutableSetOf<Pair<String, String>>()

    fun covers(req: ConfirmationRequest): Boolean = trust.covers(req)

    fun answered(req: ConfirmationRequest, yes: Boolean) {
        val first = synchronized(counted) { counted.add(req.app to req.target) }
        if (!yes) trust.no(req) else if (first) trust.yes(req, chat)
    }
}
