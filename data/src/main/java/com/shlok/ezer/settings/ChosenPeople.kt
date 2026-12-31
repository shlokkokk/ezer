package com.shlok.ezer.settings

import android.content.Context
import com.shlok.ezer.core.person.Chosen
import com.shlok.ezer.core.person.Person
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import com.shlok.ezer.diag.EzerLog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** Who the user meant by a name, for each app, so that Ezer asks only once. The user can see and forget every choice in Settings. */
class ChosenPeople(private val file: File) {
    @Serializable data class Someone(val name: String, val numbers: List<String> = emptyList(), val contact: String? = null)
    @Serializable data class Choice(val said: String, val app: String, val person: Someone, val among: List<Someone> = emptyList())
    @Serializable private data class Saved(val version: Int = 1, val choices: List<Choice> = emptyList())

    /** The newest first. A file that cannot be read counts as empty: the user is asked again. */
    fun all(): List<Choice> = synchronized(lock) {
        if (!file.isFile) return emptyList()
        runCatching { json.decodeFromString<Saved>(file.readText()).choices }
            .onFailure { EzerLog.w(TAG, "could not read who was chosen, Ezer asks again", it) }.getOrDefault(emptyList())
    }

    fun changes(): Flow<List<Choice>> = changed.map { all() }

    fun find(said: String, app: String): Chosen? = all().find { it.isFor(said, app) }?.let { c -> Chosen(c.person.person(), c.among.map { it.person() }) }

    fun remember(said: String, app: String, chosen: Chosen) = save { old ->
        listOf(Choice(said, app, chosen.person.saved(), chosen.among.map { it.saved() })) + old.filterNot { it.isFor(said, app) }
    }

    fun forget(choice: Choice) = save { old -> old.filterNot { it.isFor(choice.said, choice.app) } }

    private fun save(change: (List<Choice>) -> List<Choice>): Unit = synchronized(lock) {
        file.parentFile?.mkdirs()
        if (!AtomicFiles.write(file, json.encodeToString(Saved(choices = change(all()).take(MOST))), durable = true)) EzerLog.w(TAG, "could not save who was chosen")
        changed.value += 1
    }

    private fun Choice.isFor(said: String, app: String) = this.said.equals(said, ignoreCase = true) && this.app == app
    private fun Someone.person() = Person(name, numbers, contact)
    private fun Person.saved() = Someone(name, numbers, contact)

    companion object {
        private const val TAG = "ChosenPeople"
        private const val MOST = 300
        private val lock = Any()
        private val changed = MutableStateFlow(0)
        private val json = Json { ignoreUnknownKeys = true }

        fun get(context: Context) = ChosenPeople(File(context.applicationContext.filesDir, "settings/people.json"))
    }
}
