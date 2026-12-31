package com.shlok.ezer.core.engine.skills

import com.shlok.ezer.core.engine.memory.SensitiveFilter
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.security.MessageDigest

object SkillTree {
    const val MAX_BYTES: Long = 10L shl 20
    const val MAX_FILES: Int = 1000

    fun hash(files: Map<String, ByteArray>): String {
        val md = MessageDigest.getInstance("SHA-256")
        for (rel in files.keys.sorted()) {
            val bytes = files.getValue(rel)
            md.update(rel.toByteArray(Charsets.UTF_8))
            md.update(0)
            md.update(bytes.size.toString().toByteArray(Charsets.UTF_8))
            md.update(0)
            md.update(bytes)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun safe(rel: String): Boolean {
        if (rel.isEmpty()) return false
        if (rel.startsWith("/")) return false
        if ('\\' in rel || '\u0000' in rel) return false
        if (rel.startsWith(".git/") || rel == ".git") return false
        val segs = rel.split('/')
        for (seg in segs) {
            if (seg.isEmpty() || seg == "." || seg == "..") return false
        }
        return true
    }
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
    val display: String get() = meta.display ?: codexDisplay ?: originalName ?: name
    val manualOnly: Boolean get() = codexManualOnly || meta.manualOnly
    val mcp: List<String> get() = (meta.mcp + codexMcp).distinct()
    val totalBytes: Long get() = markdown.toByteArray(Charsets.UTF_8).size.toLong() + files.values.sumOf { it.size.toLong() }
    val treeHash: String
        get() {
            val all = LinkedHashMap<String, ByteArray>(files.size + 1)
            all[SKILL_FILE] = markdown.toByteArray(Charsets.UTF_8)
            all.putAll(files)
            return SkillTree.hash(all)
        }

    companion object {
        const val SKILL_FILE = "SKILL.md"
    }
}

object SkillDiscovery {
    private val json = Json { isLenient = true }

    private val USUAL = listOf(
        "skills", "skills/.curated", "skills/.experimental", "skills/.system",
        ".claude/skills", ".agents/skills", ".codex/skills", ".github/skills",
        ".cursor/skills", ".opencode/skills", ".gemini/skills", ".windsurf/skills",
        ".roo/skills", ".cline/skills", ".goose/skills", ".kiro/skills",
        ".trae/skills", ".qwen/skills", ".continue/skills", ".augment/skills",
        ".amp/skills", "agent-skills", "claude-skills", "plugins",
        "src/skills", "public/skills", "examples/skills", "document-skills",
    )

    private val SKIP_DIRS = setOf(
        "node_modules", ".git", "__pycache__", ".venv", "venv",
        "dist", "build", "target", "test-fixtures", "fixtures", "__tests__",
    )

    private val NOT_SKILL_MD = setOf(
        "readme.md", "license.md", "changelog.md", "contributing.md",
        "code_of_conduct.md", "security.md", "claude.md", "agents.md", "gemini.md",
    )

    private val TEXT_ENDINGS = listOf(".md", ".mdc", ".markdown")
    private const val PLUGIN = ".claude-plugin"
    private const val NAME_KEEPS = 60

    /** Finds the skills in [tree]. With a [focus], only that file or folder is looked at. */
    fun discover(tree: Map<String, ByteArray>, focus: String = ""): List<ImportCandidate> {
        val files = tree.filterKeys(SkillTree::safe)
        val at = focus.trim('/')
        if (at in files) return listOf(if (isSkillFile(at)) skill(files, folderOf(at), at) else singleFile(files, at))
        val inside = if (at.isEmpty()) files else files.filterKeys { it.startsWith("$at/") }.mapKeys { it.key.removePrefix("$at/") }
        val skillFiles = inside.keys.filter(::isSkillFile).groupBy(::folderOf).mapValues { it.value.first() }
        val folders = declared(inside, skillFiles.keys)
            .ifEmpty { listOf("").filter { it in skillFiles } }
            .ifEmpty { outermost(USUAL.flatMap { below(skillFiles.keys, it, 3) }.distinct()) }
            .ifEmpty { outermost(skillFiles.keys.filter(::wanted)) }
        val found = folders.map { skill(inside, it, skillFiles.getValue(it), folders, at.substringAfterLast('/')) }.ifEmpty { otherTexts(inside) }
        return numbered(found.map { it.copy(path = listOf(at, it.path).filter(String::isNotEmpty).joinToString("/")) })
    }

    fun normalizeName(raw: String): String = raw.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(64).trim('-')

    private fun isSkillFile(path: String) = path.substringAfterLast('/').equals(ImportCandidate.SKILL_FILE, ignoreCase = true)

    private fun folderOf(path: String) = path.substringBeforeLast('/', "")

    private fun wanted(folder: String) = folder.split('/').none { it in SKIP_DIRS }

    private fun below(folders: Set<String>, root: String, depth: Int): List<String> {
        val start = if (root.isEmpty()) "" else "$root/"
        return outermost(folders.filter { it != root && it.startsWith(start) && it.removePrefix(start).count { c -> c == '/' } < depth && wanted(it) })
    }

    /** A skill inside another one's folder is part of that one: an example, or a piece it uses. */
    private fun outermost(folders: List<String>): List<String> {
        val kept = ArrayList<String>()
        for (folder in folders.sortedBy { it.count { c -> c == '/' } }) if (kept.none { it.isEmpty() || folder.startsWith("$it/") }) kept += folder
        return kept
    }

    /** The folders a plugin list names. Plugins that live in another repository are not in this one. */
    private fun declared(files: Map<String, ByteArray>, folders: Set<String>): List<String> {
        fun read(name: String) = files["$PLUGIN/$name"]?.let { bytes ->
            try {
                json.parseToJsonElement(bytes.decodeToString()) as? JsonObject
            } catch (_: SerializationException) {
                JsonObject(emptyMap())
            }
        }
        val listed = (read("marketplace.json")?.get("plugins") as? JsonArray).orEmpty().filterIsInstance<JsonObject>().map { plugin ->
            val source = plugin["source"]
            val root = ((source as? JsonObject)?.get("path") ?: source) as? JsonPrimitive
            root?.contentOrNull.orEmpty() to plugin["skills"]
        }.filterNot { (root, _) -> root.startsWith("http") || "github.com" in root } + listOfNotNull(read("plugin.json")?.let { "" to it["skills"] })
        return listed.flatMap { (root, skills) ->
            texts(skills).ifEmpty { listOf("skills") }.map { plainPath("$root/$it") }
        }.flatMap { if (it in folders) listOf(it) else below(folders, it, 2) }.distinct()
    }

    private fun texts(value: JsonElement?): List<String> = when (value) {
        is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        is JsonPrimitive -> listOfNotNull(value.contentOrNull)
        else -> emptyList()
    }

    private fun plainPath(path: String) = path.split('/').filter { it.isNotEmpty() && it != "." }.joinToString("/")

    /** Rules, commands and notes written for other assistants, or else what the readme says. */
    private fun otherTexts(files: Map<String, ByteArray>): List<ImportCandidate> {
        val texts = files.keys.filter { path ->
            val name = path.substringAfterLast('/').lowercase()
            TEXT_ENDINGS.any(name::endsWith) && name !in NOT_SKILL_MD && wanted(folderOf(path))
        }
        val described = texts.filter { path ->
            SkillYaml.parse(files.getValue(path).decodeToString()).let { it.hadHeader && ("description" in it.fields || "name" in it.fields) }
        }
        val readme = files.keys.filter { it.substringAfterLast('/').equals("readme.md", ignoreCase = true) }.minByOrNull { it.count { c -> c == '/' } }
        return described.ifEmpty { listOfNotNull(readme ?: texts.singleOrNull()) }.map { singleFile(files, it) }
    }

    private fun numbered(found: List<ImportCandidate>): List<ImportCandidate> {
        val taken = HashSet<String>()
        return found.map { c ->
            if (taken.add(c.name)) return@map c
            val name = generateSequence(2) { it + 1 }.map { "${c.name.take(NAME_KEEPS)}-$it" }.first(taken::add)
            c.copy(name = name, fixes = c.fixes + "name_deduplicated")
        }
    }

    private fun skill(files: Map<String, ByteArray>, folder: String, file: String, all: List<String> = emptyList(), rootName: String = ""): ImportCandidate {
        val start = if (folder.isEmpty()) "" else "$folder/"
        val others = all.filter { it != folder && it.startsWith(start) }
        val attached = files.filterKeys { path -> path != file && path.startsWith(start) && others.none { path.startsWith("$it/") } }
            .mapKeys { it.key.removePrefix(start) }
        val renamed = "skill_file_renamed".takeIf { file.substringAfterLast('/') != ImportCandidate.SKILL_FILE }
        return candidate(files.getValue(file), folder, folder.ifEmpty { rootName }.substringAfterLast('/'), attached, true, renamed)
    }

    private fun singleFile(files: Map<String, ByteArray>, file: String): ImportCandidate {
        val path = "/$file".lowercase()
        val kind = when {
            path.endsWith(".mdc") -> "cursor_rule"
            "/commands/" in path -> "claude_command"
            "/agents/" in path -> "claude_agent"
            path.endsWith("/readme.md") -> "readme_main"
            else -> "single_markdown"
        }
        return candidate(files.getValue(file), file, file.substringAfterLast('/').substringBeforeLast('.'), emptyMap(), false, kind)
    }

    private fun candidate(bytes: ByteArray, path: String, fileName: String, files: Map<String, ByteArray>, standard: Boolean, kind: String?): ImportCandidate {
        val text = bytes.decodeToString().removePrefix("\uFEFF")
        val markdown = text.replace("\r\n", "\n").replace('\r', '\n')
        val meta = SkillMeta.of(markdown)
        val ownName = meta.name?.let(::normalizeName).orEmpty()
        val name = ownName.ifEmpty { normalizeName(fileName).takeIf { it != "readme" } }
            .orEmpty().ifEmpty { "skill-" + SkillTree.hash(mapOf("" to markdown.toByteArray())).take(8) }

        val codex = files["agents/openai.yaml"]?.let { SkillYaml.parseDocument(it.decodeToString()) }.orEmpty()
        val tools = SkillYaml.map(codex, "dependencies")?.get("tools") as? List<*>
        val codexMcp = tools.orEmpty().filterIsInstance<Map<*, *>>().filter { it["type"] == "mcp" }
            .mapNotNull { tool -> listOf("value", "name").firstNotNullOfOrNull { tool[it]?.toString()?.trim()?.ifEmpty { null } } }

        fun has(vararg keys: String) = SkillYaml.text(meta.fields, *keys) != null
        val fixes = listOfNotNull(
            "line_endings".takeIf { '\r' in text },
            kind,
            when {
                ownName.isEmpty() -> "name_from_path"
                ownName != meta.name -> "name_normalized"
                else -> null
            },
            "no_header".takeIf { !meta.hadHeader },
            "yaml_lenient".takeIf { meta.lenient },
            "field_alias".takeIf { (!has("description") && has("summary", "desc")) || has("title", "display_name", "displayName") },
            "description_from_body".takeIf { !has("description", "summary", "desc") },
            "when_to_use_joined".takeIf { meta.whenToUse != null },
            "codex_metadata".takeIf { codex.isNotEmpty() },
        )
        val warnings = listOfNotNull(
            "description_long".takeIf { meta.description.length > 1024 },
            "body_long".takeIf { meta.body.lines().size > 500 },
            "sensitive".takeIf { SensitiveFilter.hit(markdown) != null },
            "needs_mcp".takeIf { (meta.mcp + codexMcp).isNotEmpty() },
        )
        val found = ImportCandidate(
            name = name,
            originalName = meta.name,
            path = path,
            markdown = markdown,
            files = files,
            meta = meta,
            fixes = fixes,
            warnings = warnings,
            standard = standard,
            codexDisplay = SkillYaml.map(codex, "interface")?.let { SkillYaml.text(it, "display_name") },
            codexManualOnly = SkillYaml.map(codex, "policy")?.let { SkillYaml.flag(it, "allow_implicit_invocation") } == false,
            codexMcp = codexMcp,
        )
        return found.copy(
            blocked = when {
                meta.body.isBlank() && meta.description.isBlank() -> "empty"
                found.totalBytes > SkillTree.MAX_BYTES -> "too_large"
                files.size + 1 > SkillTree.MAX_FILES -> "too_many_files"
                else -> null
            },
        )
    }
}
