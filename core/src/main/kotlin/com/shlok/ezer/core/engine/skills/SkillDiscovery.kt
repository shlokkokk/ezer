package com.shlok.ezer.core.engine.skills

import com.shlok.ezer.core.engine.memory.SensitiveFilter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
    val display: String get() = codexDisplay ?: meta.display ?: name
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
    private val json = Json { ignoreUnknownKeys = true }

    private val CONVENTIONAL = listOf(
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

    private data class RawFound(val path: String, val dir: String, val standard: Boolean, val extraFix: String? = null)

    fun discover(tree: Map<String, ByteArray>, focus: String? = null): List<ImportCandidate> {
        val safeTree = tree.filterKeys { SkillTree.safe(it) }
        if (safeTree.isEmpty()) return emptyList()

        val found = findRaw(safeTree, focus?.takeIf { it.isNotBlank() && SkillTree.safe(it) })
        if (found.isEmpty()) return emptyList()

        val shadowed = shadow(found)
        val usedNames = LinkedHashSet<String>()
        return shadowed.map { item -> buildCandidate(safeTree, item, usedNames) }
    }

    fun normalizeName(raw: String): String =
        raw.lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(64)
            .trim('-')

    private fun findRaw(tree: Map<String, ByteArray>, focus: String?): List<RawFound> {
        // 1. Exact focus file or folder
        if (focus != null && focus in tree) {
            val file = focus.substringAfterLast('/')
            val std = file.equals(ImportCandidate.SKILL_FILE, ignoreCase = true)
            return listOf(RawFound(focus, dirOf(focus), standard = std))
        }
        if (focus != null) {
            val folder = focus.trimEnd('/')
            val focusedSkill = tree.keys.firstOrNull { path ->
                path.startsWith("$folder/") &&
                    dirOf(path) == folder &&
                    path.substringAfterLast('/').equals(ImportCandidate.SKILL_FILE, ignoreCase = true)
            }
            if (focusedSkill != null) return listOf(RawFound(focusedSkill, folder, standard = true))
        }

        // 2. Claude plugin manifests
        val pluginHits = findFromPluginManifests(tree)
        if (pluginHits.isNotEmpty()) return pluginHits

        // 3. Root SKILL.md
        tree.keys.firstOrNull { '/' !in it && it.equals(ImportCandidate.SKILL_FILE, ignoreCase = true) }?.let {
            return listOf(RawFound(it, "", standard = true))
        }

        // 4. Conventional directories (depth <= 3)
        val conv = mutableListOf<RawFound>()
        for (dir in CONVENTIONAL) {
            val prefix = "$dir/"
            for (path in tree.keys.sorted()) {
                if (!path.startsWith(prefix)) continue
                val file = path.substringAfterLast('/')
                if (!file.equals(ImportCandidate.SKILL_FILE, ignoreCase = true)) continue
                val rel = path.removePrefix(prefix)
                if (rel.count { it == '/' } <= 3 && !inSkipDir(path)) {
                    conv.add(RawFound(path, dirOf(path), standard = true))
                }
            }
        }
        if (conv.isNotEmpty()) return conv.distinctBy { it.path }

        // 5. Recursive SKILL.md skipping SKIP_DIRS
        val rec = tree.keys.sorted()
            .filter { path ->
                path.substringAfterLast('/').equals(ImportCandidate.SKILL_FILE, ignoreCase = true) && !inSkipDir(path)
            }
            .map { RawFound(it, dirOf(it), standard = true) }
        if (rec.isNotEmpty()) return rec

        // 6. Non-standard markdown fallbacks
        val mdFiles = tree.keys.sorted().filter { path ->
            val lower = path.lowercase()
            !inSkipDir(path) && (lower.endsWith(".md") || lower.endsWith(".mdc") || lower.endsWith(".markdown"))
        }
        val withHeader = mutableListOf<RawFound>()
        for (path in mdFiles) {
            val base = path.substringAfterLast('/').lowercase()
            if (base in NOT_SKILL_MD) continue
            val text = tree.getValue(path).toString(Charsets.UTF_8)
            val meta = SkillMeta.of(text)
            if (meta.hadHeader && (meta.fields.containsKey("description") || meta.fields.containsKey("name"))) {
                val fix = when {
                    path.lowercase().endsWith(".mdc") -> "cursor_rule"
                    "/commands/" in "/$path" -> "claude_command"
                    "/agents/" in "/$path" -> "claude_agent"
                    else -> null
                }
                withHeader.add(RawFound(path, dirOf(path), standard = false, extraFix = fix))
            }
        }
        if (withHeader.isNotEmpty()) return withHeader

        val readme = mdFiles
            .filter { it.substringAfterLast('/').equals("README.md", ignoreCase = true) }
            .minByOrNull { it.count { c -> c == '/' } }
        if (readme != null) return listOf(RawFound(readme, dirOf(readme), standard = false, extraFix = "readme_main"))

        val remaining = mdFiles.filter { it.substringAfterLast('/').lowercase() !in NOT_SKILL_MD }
        if (remaining.size == 1) {
            return listOf(RawFound(remaining[0], dirOf(remaining[0]), standard = false, extraFix = "single_markdown"))
        }
        return emptyList()
    }

    private fun findFromPluginManifests(tree: Map<String, ByteArray>): List<RawFound> {
        val out = mutableListOf<RawFound>()
        val roots = LinkedHashSet<String>()
        tree[".claude-plugin/marketplace.json"]?.let { bytes ->
            val obj = parseJsonObject(bytes.toString(Charsets.UTF_8))
            val plugins = obj?.get("plugins") as? JsonArray ?: return@let
            for (item in plugins) {
                val p = item as? JsonObject ?: continue
                val src = when (val s = p["source"]) {
                    is JsonPrimitive -> s.content
                    is JsonObject -> (s["path"] as? JsonPrimitive)?.content
                    else -> null
                } ?: continue
                if (src.startsWith("http") || ".github.com" in src) continue
                val cleanSrc = cleanRel(src)
                val skillsPaths = readStringList(p["skills"]).ifEmpty { listOf("skills") }
                for (sp in skillsPaths) {
                    val joined = listOfNotNull(cleanSrc.ifEmpty { null }, cleanRel(sp).ifEmpty { null }).joinToString("/")
                    if (joined.isNotEmpty()) roots.add(joined)
                }
            }
        }
        tree[".claude-plugin/plugin.json"]?.let { bytes ->
            val obj = parseJsonObject(bytes.toString(Charsets.UTF_8))
            val skillsPaths = readStringList(obj?.get("skills")).ifEmpty { listOf("skills") }
            for (sp in skillsPaths) {
                val clean = cleanRel(sp)
                if (clean.isNotEmpty()) roots.add(clean)
            }
        }
        for (root in roots) {
            val prefix = "$root/"
            for (path in tree.keys.sorted()) {
                if (!path.startsWith(prefix)) continue
                val rel = path.removePrefix(prefix)
                if (rel.count { it == '/' } <= 2 && path.substringAfterLast('/').equals(ImportCandidate.SKILL_FILE, ignoreCase = true)) {
                    out.add(RawFound(path, dirOf(path), standard = true))
                }
            }
        }
        return out.distinctBy { it.path }
    }

    private fun shadow(items: List<RawFound>): List<RawFound> {
        val sorted = items.sortedBy { it.dir.count { c -> c == '/' } }
        val kept = mutableListOf<RawFound>()
        for (item in sorted) {
            val isChild = kept.any { parent ->
                parent.standard && item.standard && parent.dir.isNotEmpty() && item.dir.startsWith("${parent.dir}/")
            }
            if (!isChild) kept.add(item)
        }
        return kept
    }

    private fun buildCandidate(tree: Map<String, ByteArray>, raw: RawFound, usedNames: MutableSet<String>): ImportCandidate {
        val fixes = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        val origText = tree.getValue(raw.path).toString(Charsets.UTF_8)
        var md = origText
        if (md.startsWith('\uFEFF')) md = md.removePrefix("\uFEFF")
        if ('\r' in md) {
            md = md.replace("\r\n", "\n").replace("\r", "\n")
            fixes.add("line_endings")
        }
        if (raw.extraFix != null) fixes.add(raw.extraFix)
        if (!raw.path.substringAfterLast('/').equals(ImportCandidate.SKILL_FILE, ignoreCase = false) &&
            raw.path.substringAfterLast('/').equals(ImportCandidate.SKILL_FILE, ignoreCase = true)
        ) {
            fixes.add("skill_file_renamed")
        }

        val meta = SkillMeta.of(md)
        if (!meta.hadHeader) fixes.add("no_header")
        if (meta.lenient) fixes.add("yaml_lenient")
        if (meta.whenToUse != null) fixes.add("when_to_use_joined")
        if (meta.hadHeader && !meta.fields.containsKey("description") && meta.description.isNotEmpty()) {
            fixes.add("description_from_body")
        }
        val hasAlias = listOf("summary", "desc", "title", "display_name", "displayName", "allowed_tools", "tools", "tags", "keywords")
            .any { meta.fields.containsKey(it) }
        if (hasAlias) fixes.add("field_alias")

        val originalName = meta.name?.ifBlank { null }
        val rawName = originalName ?: run {
            fixes.add("name_from_path")
            if (raw.standard) {
                raw.dir.substringAfterLast('/').ifEmpty {
                    raw.path.substringAfterLast('/').substringBeforeLast('.')
                }
            } else {
                raw.path.substringAfterLast('/').substringBeforeLast('.')
            }
        }
        var name = normalizeName(rawName).ifEmpty { "skill" }
        if (originalName != null && name != originalName) fixes.add("name_normalized")
        if (!usedNames.add(name)) {
            var n = 2
            while (!usedNames.add("$name-$n")) n++
            name = "$name-$n"
            fixes.add("name_deduplicated")
        }

        val sidecars = LinkedHashMap<String, ByteArray>()
        val prefix = if (raw.dir.isEmpty()) "" else "${raw.dir}/"
        for ((p, b) in tree) {
            if (p == raw.path) continue
            if (prefix.isEmpty() || p.startsWith(prefix)) {
                val rel = p.removePrefix(prefix)
                if (SkillTree.safe(rel) && !inSkipDir(rel)) {
                    sidecars[rel] = b
                }
            }
        }

        var codexDisplay: String? = null
        var codexManualOnly = false
        var codexMcp: List<String> = emptyList()
        sidecars["agents/openai.yaml"]?.let { bytes ->
            val fields = SkillYaml.parseDocument(bytes.toString(Charsets.UTF_8))
            val iface = SkillYaml.map(fields, "interface")
            codexDisplay = iface?.let { SkillYaml.text(it, "display_name") }
            val policy = SkillYaml.map(fields, "policy")
            codexManualOnly = policy?.let { SkillYaml.flag(it, "allow_implicit_invocation") } == false
            val deps = SkillYaml.map(fields, "dependencies")
            val tools = deps?.get("tools") as? List<*>
            if (tools != null) {
                codexMcp = tools.mapNotNull { t ->
                    val m = t as? Map<*, *> ?: return@mapNotNull null
                    if (m["type"]?.toString() == "mcp") {
                        (m["value"] ?: m["name"])?.toString()?.trim()?.ifEmpty { null }
                    } else {
                        null
                    }
                }.distinct()
            }
            if (codexDisplay != null || codexManualOnly || codexMcp.isNotEmpty()) {
                fixes.add("codex_metadata")
            }
        }

        if (meta.description.length > 1024) warnings.add("description_long")
        if (meta.body.lines().size > 500) warnings.add("body_long")
        if (SensitiveFilter.hit(md) != null) warnings.add("sensitive")
        if ((meta.mcp + codexMcp).isNotEmpty()) warnings.add("needs_mcp")

        val totalBytes = md.toByteArray(Charsets.UTF_8).size.toLong() + sidecars.values.sumOf { it.size.toLong() }
        val fileCount = sidecars.size + 1
        val blocked = when {
            md.isBlank() -> "empty"
            totalBytes > SkillTree.MAX_BYTES -> "too_large"
            fileCount > SkillTree.MAX_FILES -> "too_many_files"
            else -> null
        }

        return ImportCandidate(
            name = name,
            originalName = originalName,
            path = raw.dir,
            markdown = md,
            files = sidecars,
            meta = meta,
            fixes = fixes.distinct(),
            warnings = warnings.distinct(),
            standard = raw.standard,
            blocked = blocked,
            codexDisplay = codexDisplay,
            codexManualOnly = codexManualOnly,
            codexMcp = codexMcp,
        )
    }

    private fun cleanRel(raw: String): String {
        var r = raw.trim().replace('\\', '/')
        while (r.startsWith("./")) r = r.removePrefix("./")
        return r.trim('/').let { if (it == ".") "" else it }
    }

    private fun dirOf(path: String): String =
        if ('/' in path) path.substringBeforeLast('/') else ""

    private fun inSkipDir(path: String): Boolean =
        path.split('/').dropLast(1).any { it in SKIP_DIRS }

    private fun readStringList(elem: kotlinx.serialization.json.JsonElement?): List<String> = when (elem) {
        is JsonPrimitive -> listOf(elem.content).filter { it.isNotBlank() }
        is JsonArray -> elem.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) }
        else -> emptyList()
    }

    private fun parseJsonObject(text: String): JsonObject? = try {
        json.parseToJsonElement(text) as? JsonObject
    } catch (_: Exception) {
        null
    }
}
