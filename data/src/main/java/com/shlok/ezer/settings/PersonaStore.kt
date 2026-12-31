package com.shlok.ezer.settings

import com.shlok.ezer.core.engine.prompt.PersonaPrompt
import com.shlok.ezer.core.prompt.PersonaStyle
import com.shlok.ezer.core.engine.workspace.DamagedFiles
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
data class Persona(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String = "",
    val prompt: String,
    
    val style: PersonaStyle = PersonaStyle.DEFAULT,
    
    val nickname: String = "",
    
    val revision: Int = 1,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    
    val builtin: Boolean = false,
)

/** What this persona calls the assistant. [PersonaStore.assistant] also knows the name for all personas. */
val Persona.assistant: String get() = PersonaPrompt.nickname(nickname)

val Persona.changesNothing: Boolean
    get() = style.isDefault && prompt.isBlank() && assistant == PersonaPrompt.DEFAULT_NICKNAME

@Serializable
private data class PersonaFile(
    val version: Int = 1,
    val personas: List<Persona> = emptyList(),
    
    val active: String? = null,

    /** What the user calls the assistant, in every persona without a name of its own. Empty: Ezer. */
    val name: String = "",
)

class PersonaStore(private val dir: File) {
    private val file = File(dir, "personas.json")
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }
    private val _personas: MutableStateFlow<List<Persona>>
    private val _activeId: MutableStateFlow<String?>

    private val _assistant: MutableStateFlow<String>

    @Volatile private var name: String

    init {
        val loaded = load()
        name = loaded.name
        _personas = MutableStateFlow(loaded.personas)
        _activeId = MutableStateFlow(loaded.active)
        _assistant = MutableStateFlow(assistant(active()))
    }

    /** What the assistant is called right now: the name of the active persona, else the one the user gave, else Ezer. */
    val assistant: StateFlow<String> = _assistant.asStateFlow()

    fun assistant(persona: Persona?): String = PersonaPrompt.nickname(persona?.nickname, fallback = PersonaPrompt.nickname(name))

    /** Gives the assistant a [name], also in the active persona. Empty: Ezer again. */
    @Synchronized fun call(name: String): Result<Unit> = runCatching {
        require(PersonaPrompt.nicknameAccepted(name)) { "name cannot be used" }
        val clean = name.trim().replace(Regex("\\s+"), " ")
        val own = active()?.nickname.orEmpty()
        if (clean == this.name && own.isEmpty()) return@runCatching
        save(if (own.isEmpty()) _personas.value else _personas.value.map { if (it.id == _activeId.value) it.copy(nickname = "") else it }, name = clean)
    }

    val personas: StateFlow<List<Persona>> = _personas.asStateFlow()

    
    val activeId: StateFlow<String?> = _activeId.asStateFlow()

    
    fun active(): Persona? = get(_activeId.value)

    
    @Synchronized fun setActive(id: String?): Boolean {
        if (id != null && get(id) == null) return false
        if (id == _activeId.value) return true
        return runCatching { save(_personas.value, id); true }.getOrDefault(false)
    }

    fun get(id: String?): Persona? = id?.takeIf(ID::matches)?.let { key -> _personas.value.firstOrNull { it.id == key } }

    @Synchronized fun add(
        name: String, description: String, prompt: String, style: PersonaStyle = PersonaStyle.DEFAULT,
    ): Result<Persona> = runCatching {
        val now = System.currentTimeMillis()
        val persona = Persona(
            name = name.trim(), description = description.trim(), prompt = prompt.trim(), style = style,
            createdAt = now, updatedAt = now,
        )
        validate(persona)
        checkRoom()
        save(_personas.value + persona)
        persona
    }

    
    @Synchronized fun editActive(defaultName: String, change: (Persona) -> Persona): Result<Persona> = runCatching {
        val current = active()
        if (current != null) return@runCatching update(change(current)).getOrThrow()
        val now = System.currentTimeMillis()
        val created = change(Persona(name = defaultName.trim().take(PersonaPrompt.MAX_NAME), prompt = "", createdAt = now, updatedAt = now))
        if (created.changesNothing) return@runCatching created
        validate(created)
        checkRoom()
        save(_personas.value + created, created.id)
        created
    }

    
    @Synchronized fun create(name: String): Result<Persona> = runCatching {
        val now = System.currentTimeMillis()
        val persona = Persona(name = name.trim(), prompt = "", createdAt = now, updatedAt = now)
        validate(persona)
        checkRoom()
        save(_personas.value + persona, persona.id)
        persona
    }

    @Synchronized fun rename(id: String, name: String): Result<Persona> = runCatching {
        update((get(id) ?: error("persona not found")).copy(name = name.trim())).getOrThrow()
    }

    @Synchronized fun update(persona: Persona): Result<Persona> = runCatching {
        validate(persona)
        val existing = _personas.value.firstOrNull { it.id == persona.id } ?: error("persona not found")
        if (persona.copy(revision = existing.revision, createdAt = existing.createdAt, updatedAt = existing.updatedAt, builtin = existing.builtin) == existing) {
            return@runCatching existing
        }
        val next = persona.copy(
            revision = existing.revision + 1,
            createdAt = existing.createdAt,
            updatedAt = System.currentTimeMillis(),
            builtin = existing.builtin,
        )
        save(_personas.value.map { if (it.id == persona.id) next else it })
        next
    }

    
    @Synchronized fun duplicate(id: String, name: (String) -> String = { "$it (copy)" }): Result<Persona> = runCatching {
        val source = get(id) ?: error("persona not found")
        val now = System.currentTimeMillis()
        val copy = source.copy(
            id = UUID.randomUUID().toString(), name = name(source.name).trim().take(PersonaPrompt.MAX_NAME),
            revision = 1, createdAt = now, updatedAt = now, builtin = false,
        )
        validate(copy)
        checkRoom()
        save(_personas.value + copy)
        copy
    }

    @Synchronized fun delete(id: String): Boolean {
        val existing = get(id) ?: return false
        if (existing.builtin) return false
        val next = _personas.value.filterNot { it.id == id }
        return runCatching { save(next, _activeId.value.takeIf { it != id }); true }.getOrDefault(false)
    }

    private fun checkRoom() = check(_personas.value.size < MAX_PERSONAS) { "too many personas" }

    private fun validate(persona: Persona) {
        require(ID.matches(persona.id)) { "invalid persona id" }
        require(persona.name.isNotBlank()) { "name is required" }
        require(persona.name.length <= PersonaPrompt.MAX_NAME) { "name is too long" }
        require(persona.description.length <= MAX_DESCRIPTION) { "description is too long" }
        require(persona.prompt.length <= PersonaPrompt.MAX_PROMPT_CHARS) { "prompt is too long" }
        require(PersonaPrompt.nicknameAccepted(persona.nickname)) { "nickname has characters that cannot be used" }
    }

    @Synchronized private fun save(list: List<Persona>, active: String? = _activeId.value, name: String = this.name) {
        dir.mkdirs()
        val text = json.encodeToString(PersonaFile(personas = list, active = active, name = name))
        AtomicFiles.write(file, text, durable = true, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
        _personas.value = list
        _activeId.value = active
        this.name = name
        _assistant.value = assistant(active())
    }

    private class Loaded(val personas: List<Persona>, val active: String?, val name: String = "")

    private fun load(): Loaded {
        if (!file.isFile) return Loaded(emptyList(), null)
        return runCatching {
            val stored = json.decodeFromString<PersonaFile>(file.readText())
            val personas = stored.personas.filter { ID.matches(it.id) }
                .map { if (PersonaPrompt.nicknameAccepted(it.nickname)) it else it.copy(nickname = "") }
            Loaded(personas, stored.active?.takeIf { id -> personas.any { it.id == id } }, stored.name)
        }.getOrElse {
            runCatching { DamagedFiles.quarantine(file, DamagedFiles.Quarantine.RenameBad, dedupe = false) }
            Loaded(emptyList(), null)
        }
    }

    interface Owner {
        val personas: PersonaStore
    }

    companion object {
        fun of(context: android.content.Context): PersonaStore = (context.applicationContext as? Owner)?.personas
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement PersonaStore.Owner")

        const val MAX_DESCRIPTION = 160
        
        const val MAX_PERSONAS = 20
        private val ID = Regex("[A-Za-z0-9_-]{1,64}")

        fun isValidId(id: String?): Boolean = id != null && ID.matches(id)
    }
}
