package com.shlok.ezer.task

import android.content.Context
import com.shlok.ezer.core.person.OpenPerson
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import com.shlok.ezer.diag.EzerLog
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** The questions a plan left open because nobody was there. They outlive a restart of the phone. */
internal class OpenPeopleStore(private val file: File, private val now: () -> Long = System::currentTimeMillis) {
    /**
     * [hidden]: the user swiped the notification away, so it does not come back by itself. [chatMessage]: the message that chose the person in a
     * chat app. Null when it was chosen in the notification: the chat then still shows the first question, and a "1" there answers that one.
     */
    @Serializable data class Entry(val open: OpenPerson, val hidden: Boolean = false, val chatMessage: String? = null)
    @Serializable private data class Saved(val version: Int = 1, val entries: List<Entry> = emptyList())

    /** The newest first. */
    fun all(): List<Entry> = synchronized(lock) {
        if (!file.isFile) return emptyList()
        runCatching { json.decodeFromString<Saved>(file.readText()).entries }
            .onFailure { EzerLog.w(TAG, "could not read the open questions", it) }.getOrDefault(emptyList()).filter { it.open.openAt(now()) }
    }

    fun get(id: String): OpenPerson? = all().firstOrNull { it.open.id == id }?.open

    /** False when exactly this was asked a moment ago: the model may try the same message more than once. */
    fun add(open: OpenPerson): Boolean = synchronized(lock) {
        val old = get(open.id)
        if (old != null && old.chosen == null && old.text == open.text && open.at - old.at in 0..AGAIN) return false
        save(listOf(Entry(open)) + all().filterNot { it.open.id == open.id })
        true
    }

    fun choose(id: String, chatMessage: String? = null, change: (OpenPerson) -> OpenPerson): OpenPerson? = synchronized(lock) {
        val new = get(id)?.let(change) ?: return null
        save(all().map { if (it.open.id == id) Entry(new, chatMessage = chatMessage) else it })
        new
    }

    fun hide(id: String) = synchronized(lock) { save(all().map { if (it.open.id == id) it.copy(hidden = true) else it }) }

    /** Null when somebody else already took it, so a second tap sends nothing twice. */
    fun take(id: String): OpenPerson? = synchronized(lock) { get(id)?.also { save(all().filterNot { it.open.id == id }) } }

    private fun save(entries: List<Entry>) {
        file.parentFile?.mkdirs()
        if (!AtomicFiles.write(file, json.encodeToString(Saved(entries = entries.take(MOST))), durable = true)) EzerLog.w(TAG, "could not save the open questions")
    }

    companion object {
        private const val TAG = "OpenPeople"
        private const val MOST = 20
        private const val AGAIN = 60L * 60 * 1000
        private val lock = Any()
        private val json = Json { ignoreUnknownKeys = true }

        fun of(context: Context) = OpenPeopleStore(File(context.applicationContext.filesDir, "open-people.json"))
    }
}
