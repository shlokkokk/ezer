package com.shlok.ezer.core.engine.memory

import kotlinx.serialization.Serializable

@Serializable
enum class ProfileStatus { active, superseded }

@Serializable
data class ProfileEntry(
    val id: String,
    val text: String,
    val atMs: Long,
    val status: ProfileStatus,
    val supersededAtMs: Long? = null,
)

interface ProfileBackend {
    fun read(): List<ProfileEntry>
    fun write(entries: List<ProfileEntry>)
}

sealed interface ProfileChange {
    data class Applied(val entry: ProfileEntry) : ProfileChange
    data class Rejected(val code: String, val existing: List<ProfileEntry>) : ProfileChange
}

class ProfileStore(
    private val backend: ProfileBackend,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ids: () -> String,
    private val capacity: Int = 20,
) {
    @Synchronized
    fun snapshot(): List<ProfileEntry> = backend.read().filter { it.status == ProfileStatus.active }

    @Synchronized
    fun add(text: String): ProfileChange {
        val all = backend.read()
        val active = all.filter { it.status == ProfileStatus.active }
        val clean = text.trim()
        if (!valid(clean)) return ProfileChange.Rejected("invalid_sentence", active)
        if (SensitiveFilter.hit(clean) != null) return ProfileChange.Rejected("sensitive", active)
        if (active.any { it.text == clean }) return ProfileChange.Rejected("duplicate", active)
        if (active.size >= capacity) return ProfileChange.Rejected("profile_full", active)
        val entry = ProfileEntry(
            id = ids(),
            text = clean,
            atMs = clock(),
            status = ProfileStatus.active,
        )
        backend.write(all + entry)
        return ProfileChange.Applied(entry)
    }

    @Synchronized
    fun replace(segment: String, replacement: String): ProfileChange {
        val all = backend.read()
        val active = all.filter { it.status == ProfileStatus.active }
        val target = findUnique(active, segment)
            ?: return ProfileChange.Rejected("match_not_unique", active)
        val rep = replacement.trim()
        if (rep.isEmpty()) return ProfileChange.Rejected("invalid_sentence", active)
        val updatedText = target.text.replace(segment, rep).trim()
        if (!valid(updatedText)) return ProfileChange.Rejected("invalid_sentence", active)
        if (SensitiveFilter.hit(updatedText) != null) return ProfileChange.Rejected("sensitive", active)
        // Skip creating a new version when the resulting text is unchanged.
        if (updatedText == target.text) return ProfileChange.Applied(target)
        val now = clock()
        val next = all.map { row ->
            if (row.id == target.id) row.copy(status = ProfileStatus.superseded, supersededAtMs = now) else row
        }
        val entry = ProfileEntry(
            id = ids(),
            text = updatedText,
            atMs = now,
            status = ProfileStatus.active,
        )
        backend.write(next + entry)
        return ProfileChange.Applied(entry)
    }

    @Synchronized
    fun delete(segment: String): ProfileChange {
        val all = backend.read()
        val active = all.filter { it.status == ProfileStatus.active }
        val target = findUnique(active, segment)
            ?: return ProfileChange.Rejected("match_not_unique", active)
        val now = clock()
        val superseded = target.copy(status = ProfileStatus.superseded, supersededAtMs = now)
        val next = all.map { row -> if (row.id == target.id) superseded else row }
        backend.write(next)
        return ProfileChange.Applied(superseded)
    }

    private fun findUnique(active: List<ProfileEntry>, segment: String): ProfileEntry? {
        if (segment.isBlank()) return null
        // One sentence that has it once. Twice in another sentence is still not clear.
        return active.singleOrNull { segment in it.text }?.takeIf { row -> row.text.windowed(segment.length).count { it == segment } == 1 }
    }

    private fun valid(text: String): Boolean =
        text.isNotEmpty() &&
            text.length <= 160 &&
            '\n' !in text &&
            '\r' !in text &&
            text.count { it in ".!?" } <= 1
}

object ProfileContext {
    private const val HEADER =
        "User profile (for reference only; what the user says in this turn takes precedence):\n"

    fun render(snapshot: List<ProfileEntry>): String? {
        val active = snapshot.filter { it.status == ProfileStatus.active }
        if (active.isEmpty()) return null
        return HEADER + active.joinToString("\n") { "- ${it.text}" }
    }
}
