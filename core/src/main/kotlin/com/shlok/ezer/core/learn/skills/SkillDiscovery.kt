package com.shlok.ezer.core.learn.skills

import com.shlok.ezer.core.learn.memory.SensitiveFilter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.security.MessageDigest

object SkillTree {
    
    const val MAX_BYTES = 10L shl 20
    const val MAX_FILES = 1000

    
    fun hash(files: Map<String, ByteArray>): String {
        val md = MessageDigest.getInstance("SHA-256")
        for ((rel, bytes) in files.toSortedMap()) {
            md.update(rel.toByteArray(Charsets.UTF_8)); md.update(0)
            md.update(bytes.size.toString().toByteArray()); md.update(0)
            md.update(bytes)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    
    fun safe(rel: String): Boolean =
        rel.isNotEmpty() && !rel.startsWith("/") && '\\' !in rel && '\u0000' !in rel &&
            rel.split('/').none { it.isEmpty() || it == "." || it == ".." } && !rel.startsWith(".git/")
}

data class ImportCandidate(
    
    val name: String,
    
    val originalName: String?,
    
    val path: String,
    
    val markdown: String,
    val files: Map<String, ByteArray>,
    val meta: SkillMeta,
    
    val fixes: List<String>,
    
    val warnings: List<String>,
    
    val standard: Boolean,
    
    val blocked: String? = null,
    
    val codexDisplay: String? = null,
    val codexManualOnly: Boolean = false,
    val codexMcp: List<String> = emptyList(),
) {
    val display: String get() = meta.display ?: codexDisplay ?: originalName?.takeIf { it != name } ?: name
    val manualOnly: Boolean get() = meta.manualOnly || codexManualOnly
    val mcp: List<String> get() = (meta.mcp + codexMcp).distinct()
    val totalBytes: Long get() = markdown.toByteArray().size.toLong() + files.values.sumOf { it.size.toLong() }
    
    val treeHash: String get() = SkillTree.hash(files + (SKILL_FILE to markdown.toByteArray(Charsets.UTF_8)))

    companion object { const val SKILL_FILE = "SKILL.md" }
}

object SkillDiscovery {
    private val CONVENTIONAL = listOf(
        "skills", "skills/.curated", "skills/.experimental", "skills/.system", ".claude/skills", ".agents/skills", ".codex/skills",
        ".github/skills", ".cursor/skills", ".opencode/skills", ".gemini/skills", ".windsurf/skills", ".roo/skills", ".cline/skills",
        ".goose/skills", ".kiro/skills", ".trae/skills", ".qwen/skills", ".continue/skills", ".augment/skills", ".amp/skills",
        "agent-skills", "claude-skills", "plugins", "src/skills", "public/skills", "examples/skills", "document-skills",
    )
    private val SKIP_DIRS = setOf("node_modules", ".git", "__pycache__", ".venv", "venv", "dist", "build", "target", "test-fixtures", "fixtures", "__tests__")
    private val NOT_SKILL_MD = setOf("readme.md", "license.md", "changelog.md", "contributing.md", "code_of_conduct.md", "security.md", "claude.md", "agents.md", "gemini.md")
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    
    fun discover(tree: Map<String, ByteArray>, focus: String = ""): List<ImportCandidate> {
        val all = tree.filterKeys(SkillTree::safe)
        val f = focus.trim('/')
        if (f.isNotEmpty() && f in all) {
            val dir = f.substringBeforeLast('/', "")
            return if (f.substringAfterLast('/').equals(ImportCandidate.SKILL_FILE, true)) listOf(build(all, dir, f, standard = true, taken = emptySet()))
            else listOf(build(all, f, f, standard = false, taken = emptySet()))
        }
        val scoped = if (f.isEmpty()) all else all.filterKeys { it.startsWith("$f/") }.mapKeys { it.key.removePrefix("$f/") }
        val dirs = declared(scoped) ?: rootSkill(scoped) ?: conventional(scoped) ?: recursive(scoped)
        val candidates = if (dirs.isNotEmpty()) {
            dirs.map { d -> d to skillFileIn(scoped, d)!! }.let { found ->
                val taken = found.map { it.first }.toSet()
                found.map { (d, file) -> build(scoped, d, file, standard = true, taken = taken, rootName = f.substringAfterLast('/')) }
            }
        } else nonStandard(scoped)
        val prefix = if (f.isEmpty()) "" else "$f/"
        return unique(candidates.map { it.copy(path = (prefix + it.path).trimEnd('/')) })
    }

    
    private fun unique(list: List<ImportCandidate>): List<ImportCandidate> {
        val seen = HashMap<String, Int>()
        return list.map { c ->
            val n = seen.merge(c.name, 1, Int::plus)!!
            if (n == 1) c else c.copy(name = "${c.name.take(60)}-$n", fixes = c.fixes + "name_deduplicated")
        }
    }

    private fun skillFileIn(tree: Map<String, ByteArray>, dir: String): String? {
        val p = if (dir.isEmpty()) "" else "$dir/"
        return tree.keys.firstOrNull { it.startsWith(p) && it.removePrefix(p).equals(ImportCandidate.SKILL_FILE, true) }
    }

    private fun hasSkill(tree: Map<String, ByteArray>, dir: String) = skillFileIn(tree, dir) != null

    private fun declared(tree: Map<String, ByteArray>): List<String>? {
        val dirs = linkedSetOf<String>()
        fun norm(p: String) = p.split('/').filter { it.isNotEmpty() && it != "." }.joinToString("/")
        fun addSkillsOf(root: String, skills: kotlinx.serialization.json.JsonElement?) {
            val base = norm(root)
            val listed = when (skills) {
                is JsonPrimitive -> listOfNotNull(skills.contentOrNull)
                is JsonArray -> skills.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                else -> emptyList()
            }
            val roots = listed.ifEmpty { listOf("skills") }.map { s -> listOf(base, norm(s)).filter { it.isNotEmpty() }.joinToString("/") }
            for (r in roots) {
                if (hasSkill(tree, r)) dirs += r else dirs += within(tree, r, 2)
            }
        }
        tree[".claude-plugin/marketplace.json"]?.let { bytes ->
            val doc = runCatching { json.parseToJsonElement(bytes.decodeToString()) as? JsonObject }.getOrNull()
            (doc?.get("plugins") as? JsonArray)?.forEach { p ->
                val o = p as? JsonObject ?: return@forEach
                val src = when (val s = o["source"]) {
                    is JsonPrimitive -> s.contentOrNull
                    is JsonObject -> (s["path"] as? JsonPrimitive)?.contentOrNull
                    else -> null
                } ?: ""
                if (src.startsWith("http") || src.contains("github.com")) return@forEach
                addSkillsOf(src, o["skills"])
            }
        }
        tree[".claude-plugin/plugin.json"]?.let { bytes ->
            val doc = runCatching { json.parseToJsonElement(bytes.decodeToString()) as? JsonObject }.getOrNull()
            addSkillsOf("", doc?.get("skills"))
        }
        return dirs.filter { hasSkill(tree, it) }.takeIf { it.isNotEmpty() }
    }

    private fun rootSkill(tree: Map<String, ByteArray>): List<String>? = if (hasSkill(tree, "")) listOf("") else null

    private fun conventional(tree: Map<String, ByteArray>): List<String>? =
        CONVENTIONAL.flatMap { within(tree, it, 3) }.distinct().let(::shadow).takeIf { it.isNotEmpty() }

    private fun recursive(tree: Map<String, ByteArray>): List<String> =
        tree.keys.filter { it.substringAfterLast('/').equals(ImportCandidate.SKILL_FILE, true) }
            .map { it.substringBeforeLast('/', "") }
            .filter { d -> d.split('/').none { it in SKIP_DIRS } }
            .let(::shadow)

    
    private fun within(tree: Map<String, ByteArray>, root: String, depth: Int): List<String> {
        val p = if (root.isEmpty()) "" else "$root/"
        return tree.keys.filter { it.startsWith(p) && it.substringAfterLast('/').equals(ImportCandidate.SKILL_FILE, true) }
            .map { it.substringBeforeLast('/', "") }
            .filter { d -> d.removePrefix(p).split('/').size <= depth && d != root && d.split('/').none { it in SKIP_DIRS } }
            .let(::shadow)
    }

    
    private fun shadow(dirs: List<String>): List<String> = dirs.sortedBy { it.count { c -> c == '/' } }.fold(mutableListOf()) { acc, d ->
        if (acc.none { a -> a.isEmpty() || d.startsWith("$a/") }) acc += d
        acc
    }

    
    private fun nonStandard(tree: Map<String, ByteArray>): List<ImportCandidate> {
        val mds = tree.keys.filter { k ->
            val n = k.substringAfterLast('/').lowercase()
            (n.endsWith(".md") || n.endsWith(".mdc") || n.endsWith(".markdown")) && n !in NOT_SKILL_MD &&
                k.split('/').dropLast(1).none { it in SKIP_DIRS }
        }
        val withHeader = mds.filter { k ->
            val meta = SkillYaml.parse(tree[k]!!.decodeToString())
            meta.hadHeader && (meta.fields.containsKey("description") || meta.fields.containsKey("name"))
        }
        val picked = withHeader.ifEmpty {
            val readme = tree.keys.filter { it.substringAfterLast('/').equals("README.md", true) }.minByOrNull { it.count { c -> c == '/' } }
            listOfNotNull(readme ?: mds.singleOrNull())
        }
        return picked.map { file -> build(tree, file, file, standard = false, taken = emptySet()) }
    }

    
    private fun build(tree: Map<String, ByteArray>, dir: String, file: String, standard: Boolean, taken: Set<String>, rootName: String = ""): ImportCandidate {
        val fixes = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val single = dir == file
        val text = tree[file]!!.decodeToString().removePrefix("﻿")
        if (text.contains('\r')) fixes += "line_endings"
        val markdown = text.replace("\r\n", "\n").replace('\r', '\n')
        val meta = SkillMeta.of(markdown)
        val p = if (dir.isEmpty()) "" else "$dir/"
        val others = taken.filter { it != dir && (dir.isEmpty() || it.startsWith(p)) }
        val files = if (single) emptyMap() else tree.filterKeys { k ->
            k.startsWith(p) && k != file && others.none { o -> k.startsWith("$o/") }
        }.mapKeys { it.key.removePrefix(p) }
        if (!single && file.substringAfterLast('/') != ImportCandidate.SKILL_FILE) fixes += "skill_file_renamed"
        val base = (if (single) file.substringAfterLast('/').substringBeforeLast('.') else dir.ifEmpty { rootName }.substringAfterLast('/'))
        val original = meta.name
        val fromName = original?.let(::normalizeName)?.takeIf { it.isNotEmpty() }
        val name = fromName ?: normalizeName(base).takeIf { it.isNotEmpty() && !it.equals("readme", true) }
            ?: "skill-" + SkillTree.hash(mapOf("" to markdown.toByteArray())).take(8)
        when {
            original == null -> fixes += "name_from_path"
            fromName == null -> fixes += "name_from_path"
            fromName != original -> fixes += "name_normalized"
        }
        if (!meta.hadHeader) fixes += "no_header"
        if (meta.lenient) fixes += "yaml_lenient"
        if (SkillYaml.text(meta.fields, "description") == null) fixes += if (SkillYaml.text(meta.fields, "summary", "desc") != null) "field_alias" else "description_from_body"
        if (SkillYaml.text(meta.fields, "title", "display_name", "displayName") != null) fixes += "field_alias"
        if (meta.whenToUse != null) fixes += "when_to_use_joined"
        val kind = sourceKind(file, single)
        kind?.let { fixes += it }
        if (meta.description.length > 1024) warnings += "description_long"
        if (meta.body.lines().size > 500) warnings += "body_long"
        if (SensitiveFilter.hit(markdown) != null) warnings += "sensitive"
        if (meta.mcp.isNotEmpty()) warnings += "needs_mcp"
        val openai = files["agents/openai.yaml"]?.decodeToString()?.let { SkillYaml.parse("---\n$it\n---\n").fields }.orEmpty()
        val iface = SkillYaml.map(openai, "interface")
        val policy = SkillYaml.map(openai, "policy")
        val deps = (SkillYaml.map(openai, "dependencies")["tools"] as? List<*>).orEmpty().mapNotNull { t ->
            @Suppress("UNCHECKED_CAST") (t as? Map<String, Any?>)?.let { m -> if (SkillYaml.text(m, "type") == "mcp") SkillYaml.text(m, "value", "name") else null }
        }
        if (openai.isNotEmpty()) fixes += "codex_metadata"
        val bytes = markdown.toByteArray().size.toLong() + files.values.sumOf { it.size.toLong() }
        val blocked = when {
            meta.body.isBlank() && meta.description.isBlank() -> "empty"
            bytes > SkillTree.MAX_BYTES -> "too_large"
            files.size + 1 > SkillTree.MAX_FILES -> "too_many_files"
            else -> null
        }
        return ImportCandidate(
            name = name, originalName = original, path = if (single) file else dir, markdown = markdown, files = files, meta = meta,
            fixes = fixes.distinct(), warnings = warnings.distinct(), standard = standard, blocked = blocked,
            codexDisplay = SkillYaml.text(iface, "display_name"),
            codexManualOnly = SkillYaml.flag(policy, "allow_implicit_invocation") == false,
            codexMcp = deps,
        )
    }

    
    private fun sourceKind(file: String, single: Boolean): String? {
        if (!single) return null
        val lower = file.lowercase()
        return when {
            lower.endsWith(".mdc") -> "cursor_rule"
            "/commands/" in "/$lower" -> "claude_command"
            "/agents/" in "/$lower" -> "claude_agent"
            lower.substringAfterLast('/') == "readme.md" -> "readme_main"
            lower.substringAfterLast('/') == "skill.md" -> null
            else -> "single_markdown"
        }
    }

    
    fun normalizeName(raw: String): String =
        raw.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(64).trim('-')
}
