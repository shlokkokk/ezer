package com.shlok.ezer.core.engine.skills

import java.security.MessageDigest

enum class SkillStatus {
    active,
    pending,
    suspended,
    trial,
}

data class PersonalSkill(
    val name: String,
    val markdown: String,
    val status: SkillStatus,
    val learnedFrom: String?,
    val replacesDraftOf: String?,
    val createdAt: Long,
    val outcomes: List<String>,
    val baseHash: String? = null,
    val source: String? = null,
    val origin: SkillOrigin? = null,
) {
    val standardImport: Boolean get() = origin?.standard == true
    val createdByUser: Boolean get() = source == SOURCE_USER
    val imported: Boolean get() = source == SOURCE_IMPORTED

    fun restoredStatus(): SkillStatus =
        if ((learnedFrom != null || createdByUser || imported) && SkillResult.verified.name !in outcomes) {
            SkillStatus.trial
        } else {
            SkillStatus.active
        }

    companion object {
        const val SOURCE_USER = "user"
        const val SOURCE_IMPORTED = "imported"
    }
}

data class SkillRevision(
    val id: String,
    val operation: String,
    val atMs: Long,
)

interface PersonalSkills {
    fun list(): List<PersonalSkill>
    fun get(name: String): PersonalSkill?
    fun put(s: PersonalSkill)
    fun remove(name: String)
    fun update(name: String, transform: (PersonalSkill) -> PersonalSkill?): PersonalSkill?
    fun pending(): List<PersonalSkill>
    fun drafts(): Map<String, PersonalSkill>
    fun putPending(id: String, s: PersonalSkill)
    fun approve(id: String, editedMarkdown: String? = null): PersonalSkill?
    fun reject(id: String)
    fun rejected(id: String): Boolean = false
    fun revisions(name: String): List<SkillRevision> = emptyList()
    fun restore(revision: String): Boolean = false
    fun files(name: String): List<String> = emptyList()
    fun readFile(name: String, rel: String): ByteArray? = null
    fun draftFiles(id: String): Map<String, ByteArray> = emptyMap()
    fun putImported(s: PersonalSkill, files: Map<String, ByteArray>, pendingId: String? = null) {
        if (pendingId == null) put(s) else putPending(pendingId, s)
    }

    companion object {
        val NAME: Regex = Regex("[a-z0-9]+(?:-[a-z0-9]+)*")

        fun version(md: String): String = fingerprint(md).take(12)

        fun fingerprint(md: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(md.toByteArray(Charsets.UTF_8))
            return buildString(digest.size * 2) {
                for (b in digest) {
                    val v = b.toInt() and 0xff
                    append(HEX[v ushr 4])
                    append(HEX[v and 0x0f])
                }
            }
        }

        fun withName(md: String, name: String): String = withField(md, "name", name)

        fun withField(md: String, key: String, value: String): String {
            val normalized = md.replace("\r\n", "\n")
            if (!normalized.startsWith("---\n")) return md
            val lines = normalized.split('\n')
            val end = (1 until lines.size).firstOrNull { lines[it].trimEnd() == "---" } ?: return md
            val header = mutableListOf<String>()
            var replaced = false
            for (i in 1 until end) {
                val line = lines[i]
                if (isField(line, key)) {
                    if (!replaced) {
                        header.add("$key: $value")
                        replaced = true
                    }
                } else {
                    header.add(line)
                }
            }
            if (!replaced) header.add("$key: $value")
            return buildString {
                append("---\n")
                for (h in header) {
                    append(h).append('\n')
                }
                append("---")
                if (end + 1 < lines.size) {
                    append('\n')
                    append(lines.subList(end + 1, lines.size).joinToString("\n"))
                }
            }
        }

        fun withoutField(md: String, key: String): String {
            val normalized = md.replace("\r\n", "\n")
            if (!normalized.startsWith("---\n")) return md
            val lines = normalized.split('\n')
            val end = (1 until lines.size).firstOrNull { lines[it].trimEnd() == "---" } ?: return md
            val header = lines.subList(1, end).filterNot { isField(it, key) }
            return buildString {
                append("---\n")
                for (h in header) {
                    append(h).append('\n')
                }
                append("---")
                if (end + 1 < lines.size) {
                    append('\n')
                    append(lines.subList(end + 1, lines.size).joinToString("\n"))
                }
            }
        }

        private fun isField(line: String, key: String): Boolean {
            val trimmed = line.trimStart()
            if (trimmed.startsWith("#")) return false
            val colon = trimmed.indexOf(':')
            return colon > 0 && trimmed.substring(0, colon).trim() == key
        }

        private const val HEX = "0123456789abcdef"
    }
}
