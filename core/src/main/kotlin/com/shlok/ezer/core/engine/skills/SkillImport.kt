package com.shlok.ezer.core.engine.skills

import com.shlok.ezer.core.engine.knowledge.FrontMatter

object SkillImport {
    private val LOCAL_FIELDS = listOf("updates", "learned_from", "source")
    private val STANDARD_FIELDS = setOf("name", "description", "license", "compatibility", "allowed-tools", "metadata")

    sealed interface Result {
        data class Ready(val id: String, val skill: PersonalSkill) : Result
        data class Rejected(val problem: String) : Result
    }

    fun shareable(md: String): String {
        var out = md
        for (f in LOCAL_FIELDS) {
            out = PersonalSkills.withoutField(out, f)
        }
        return out
    }

    fun standardMarkdown(md: String): String {
        val parsed = SkillYaml.parse(shareable(md))
        if (!parsed.hadHeader) return md
        val out = LinkedHashMap<String, Any?>()
        val extra = LinkedHashMap<String, Any?>()
        for ((k, v) in parsed.fields) {
            if (k in STANDARD_FIELDS) {
                if (k == "metadata" && v is Map<*, *>) {
                    for ((mk, mv) in v) {
                        if (mk != null) extra[mk.toString()] = mv
                    }
                } else {
                    out[k] = v
                }
            } else {
                extra[k] = v
            }
        }
        if (extra.isNotEmpty()) out["metadata"] = extra
        return SkillYaml.render(out, parsed.body)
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
        if (raw.length > 8000) return Result.Rejected("too_long")
        val problem = SkillDrafter.validate(raw, toolNames, scriptTool, runnableScripts)
        if (problem != null) return Result.Rejected(problem)
        val (fm, _) = FrontMatter.parse(raw)
        val name = (fm["name"] as? String)?.trim().orEmpty()
        if (name in builtinNames) return Result.Rejected("builtin_name")
        if (store.pending().any { it.name == name }) return Result.Rejected("draft_pending")
        val cleaned = PersonalSkills.withField(raw, "source", PersonalSkill.SOURCE_IMPORTED)
        val skill = PersonalSkill(
            name = name,
            markdown = cleaned,
            status = SkillStatus.pending,
            learnedFrom = null,
            replacesDraftOf = null,
            createdAt = now,
            outcomes = emptyList(),
            source = PersonalSkill.SOURCE_IMPORTED,
        )
        return Result.Ready(id = id, skill = skill)
    }
}

object SkillImporter {
    data class Placement(
        val name: String,
        val replaces: Boolean,
        val renamed: Boolean,
    )

    fun place(
        c: ImportCandidate,
        origin: SkillOrigin,
        store: PersonalSkills,
        builtinNames: Set<String>,
        reserved: Set<String> = emptySet(),
    ): Placement {
        val base = c.name
        if (base in builtinNames) {
            var candidate = "${base.take(55)}-imported"
            var n = 2
            while (candidate in reserved || candidate in builtinNames || store.get(candidate) != null) {
                candidate = "${base.take(55)}-imported-$n"
                n++
            }
            return Placement(name = candidate, replaces = false, renamed = true)
        }
        val existing = store.get(base)
        if (existing != null) {
            val sameSource = origin.url != null &&
                existing.origin?.url == origin.url &&
                existing.origin?.path == origin.path
            if (sameSource && base !in reserved) {
                return Placement(name = base, replaces = true, renamed = false)
            }
            var n = 2
            var candidate = "$base-$n"
            while (candidate in reserved || candidate in builtinNames || store.get(candidate) != null) {
                n++
                candidate = "$base-$n"
            }
            return Placement(name = candidate, replaces = false, renamed = true)
        }
        if (base in reserved) {
            var n = 2
            var candidate = "$base-$n"
            while (candidate in reserved || candidate in builtinNames || store.get(candidate) != null) {
                n++
                candidate = "$base-$n"
            }
            return Placement(name = candidate, replaces = false, renamed = true)
        }
        return Placement(name = base, replaces = false, renamed = false)
    }

    fun isEzerFormat(
        c: ImportCandidate,
        toolNames: Set<String>,
        scriptTool: String?,
        runnableScripts: Set<String>,
    ): Boolean = c.files.isEmpty() && SkillDrafter.validate(c.markdown, toolNames, scriptTool, runnableScripts) == null

    fun build(
        c: ImportCandidate,
        origin: SkillOrigin,
        name: String,
        status: SkillStatus,
        now: Long,
        ezerFormat: Boolean,
    ): Pair<PersonalSkill, Map<String, ByteArray>> {
        val md = if (ezerFormat && c.name != name) PersonalSkills.withName(c.markdown, name) else c.markdown
        val fullOrigin = origin.copy(
            path = c.path,
            importedAt = now,
            treeHash = c.treeHash,
            license = origin.license ?: c.meta.license,
            adapters = c.fixes,
            format = if (ezerFormat) SkillOrigin.FORMAT_EZER else SkillOrigin.FORMAT_STANDARD,
            display = c.codexDisplay,
            manualOnly = c.manualOnly,
            mcp = c.mcp,
        )
        val skill = PersonalSkill(
            name = name,
            markdown = md,
            status = status,
            learnedFrom = null,
            replacesDraftOf = null,
            createdAt = now,
            outcomes = emptyList(),
            source = PersonalSkill.SOURCE_IMPORTED,
            origin = fullOrigin,
        )
        return skill to c.files
    }
}
