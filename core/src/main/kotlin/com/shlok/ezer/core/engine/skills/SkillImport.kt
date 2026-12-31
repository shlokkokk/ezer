package com.shlok.ezer.core.engine.skills

import com.shlok.ezer.core.engine.knowledge.FrontMatter

/** Checks a skill the user pasted or shared, in Ezer's own form. */
object SkillImport {
    private val LOCAL_FIELDS = listOf("updates", "learned_from", "source")
    private val STANDARD_FIELDS = setOf("name", "description", "license", "compatibility", "allowed-tools", "metadata")

    sealed interface Result {
        data class Ready(val id: String, val skill: PersonalSkill) : Result
        data class Rejected(val problem: String) : Result
    }

    /** Without the lines that mean something only on this phone. */
    fun shareable(md: String): String = LOCAL_FIELDS.fold(md.replace("\r\n", "\n"), PersonalSkills::withoutField)

    /** The form other assistants read: a field they do not know goes under metadata. A text that needs no change stays as it is. */
    fun standardMarkdown(md: String): String {
        val parsed = SkillYaml.parse(md)
        val (known, own) = parsed.fields.entries.partition { it.key in STANDARD_FIELDS }
        if (own.isEmpty()) return md
        val metadata = SkillYaml.map(parsed.fields, "metadata").orEmpty() + own.associate { it.toPair() }
        return SkillYaml.render(known.associate { it.toPair() } + ("metadata" to metadata), parsed.body)
    }

    fun prepare(
        raw: String,
        store: PersonalSkills,
        builtinNames: Set<String>,
        toolNames: Set<String>,
        scriptTool: String?,
        runnableScripts: Set<String> = emptySet(),
        id: String,
        now: Long,
    ): Result {
        if (raw.length > SkillDrafter.MAX_CHARS * 2) return Result.Rejected("too_long")
        val md = PersonalSkills.withField(shareable(SkillDrafter.stripFence(raw)), "source", PersonalSkill.SOURCE_IMPORTED)
        SkillDrafter.validate(md, toolNames, scriptTool, runnableScripts)?.let { return Result.Rejected(it) }
        val name = FrontMatter.parse(md).first["name"] as String
        if (name in builtinNames) return Result.Rejected("builtin_name")
        if (store.pending().any { name == it.name || name == it.replacesDraftOf }) return Result.Rejected("draft_pending")
        val replaced = store.get(name)
        val skill = PersonalSkill(
            name = name,
            markdown = md,
            status = SkillStatus.pending,
            learnedFrom = null,
            replacesDraftOf = replaced?.name,
            createdAt = now,
            outcomes = emptyList(),
            baseHash = replaced?.let { PersonalSkills.fingerprint(it.markdown) },
            source = PersonalSkill.SOURCE_IMPORTED,
        )
        return Result.Ready(id, skill)
    }
}

/** Gives a skill found in a repository, archive or folder its place among the user's own. */
object SkillImporter {
    private const val BUILTIN_NAME_KEEPS = 55
    private const val NUMBERED_NAME_KEEPS = 60

    data class Placement(
        val name: String,
        val replaces: Boolean,
        val renamed: Boolean,
    )

    /** The same skill from the same place replaces the one that is there. Anything else gets a name of its own. */
    fun place(
        c: ImportCandidate,
        origin: SkillOrigin,
        store: PersonalSkills,
        builtinNames: Set<String>,
        reserved: Set<String> = emptySet(),
    ): Placement {
        val waiting = store.pending().map { it.name }.toSet()
        fun free(name: String) = name !in reserved && name !in waiting && name !in builtinNames && store.get(name) == null
        val wanted = if (c.name in builtinNames) "${c.name.take(BUILTIN_NAME_KEEPS)}-imported" else c.name
        val there = store.get(wanted)?.origin
        val sameSkill = there?.url != null && there.url == origin.url && there.path == c.path
        return when {
            sameSkill && wanted !in reserved -> Placement(wanted, replaces = true, renamed = wanted != c.name)
            free(wanted) -> Placement(wanted, replaces = false, renamed = wanted != c.name)
            else -> Placement(generateSequence(2) { it + 1 }.map { "${wanted.take(NUMBERED_NAME_KEEPS)}-$it" }.first(::free), replaces = false, renamed = true)
        }
    }

    fun isEzerFormat(
        c: ImportCandidate,
        toolNames: Set<String>,
        scriptTool: String?,
        runnableScripts: Set<String>,
    ): Boolean = c.files.isEmpty() && SkillDrafter.validate(c.markdown, toolNames, scriptTool, runnableScripts) == null

    /** A skill in Ezer's form is one text that carries its own name. Any other keeps its text exactly as it came, with its files. */
    fun build(
        c: ImportCandidate,
        origin: SkillOrigin,
        name: String,
        status: SkillStatus,
        now: Long,
        ezerFormat: Boolean,
    ): Pair<PersonalSkill, Map<String, ByteArray>> {
        val markdown = if (!ezerFormat) c.markdown else {
            PersonalSkills.withName(PersonalSkills.withField(SkillImport.shareable(c.markdown), "source", PersonalSkill.SOURCE_IMPORTED), name)
        }
        val skill = PersonalSkill(
            name = name,
            markdown = markdown,
            status = status,
            learnedFrom = null,
            replacesDraftOf = null,
            createdAt = now,
            outcomes = emptyList(),
            source = PersonalSkill.SOURCE_IMPORTED,
            origin = origin.copy(
                path = c.path,
                importedAt = now,
                treeHash = c.treeHash,
                license = c.meta.license,
                adapters = c.fixes,
                format = if (ezerFormat) SkillOrigin.FORMAT_EZER else SkillOrigin.FORMAT_STANDARD,
                display = c.codexDisplay,
                manualOnly = c.manualOnly,
                mcp = c.mcp,
            ),
        )
        return skill to if (ezerFormat) emptyMap() else c.files
    }
}
