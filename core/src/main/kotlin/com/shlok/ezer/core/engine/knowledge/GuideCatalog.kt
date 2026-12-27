package com.shlok.ezer.core.engine.knowledge

import com.shlok.ezer.core.engine.skills.ImportedSkillNote
import com.shlok.ezer.core.engine.skills.PLUGIN_KIND
import com.shlok.ezer.core.engine.skills.PersonalSkill
import com.shlok.ezer.core.engine.skills.PersonalSkills
import com.shlok.ezer.core.engine.skills.PluginSkills
import com.shlok.ezer.core.engine.skills.SkillMeta
import com.shlok.ezer.core.engine.skills.SkillStatus
import com.shlok.ezer.core.engine.teach.TeachSkill
import com.shlok.ezer.core.model.takeWhole
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

const val UNAVAILABLE_TOOLS_NOTE =
    "(Note: scripts mentioned in the text and tools this phone does not have are not available; use only the tools in your tool list.)"
const val SANDBOX_TOOLS_NOTE =
    "(Note: scripts marked runnable can be run with run_bundled_script; other scripts and tools this phone does not have are not available.)"
const val VIEW_LIMIT = 12_000
const val FIND_LIMIT = 10
const val RECOMMEND_MIN_SCORE = 60
const val PERSONAL_KIND = "personal"

val KNOWLEDGE_KINDS: Set<String> = setOf(KnowledgeIndex.APP, KnowledgeIndex.SITE)
val SKILL_KINDS: Set<String> = setOf(KnowledgeIndex.SKILL, PERSONAL_KIND, PLUGIN_KIND)

fun toolsNote(sandboxAvailable: Boolean): String =
    if (sandboxAvailable) SANDBOX_TOOLS_NOTE else UNAVAILABLE_TOOLS_NOTE

data class GuideInfo(
    val kind: String,
    val name: String,
    val display: String,
    val description: String,
    val aliases: List<String>,
    val terms: List<String>,
    val files: List<String>,
    val apps: List<String> = emptyList(),
    val sites: List<String> = emptyList(),
    val indexed: Boolean = true,
    val imported: Boolean = false,
)

data class SkillPlaces(
    val packages: Set<String> = emptySet(),
    val domains: Set<String> = emptySet(),
) {
    val declared: Boolean get() = packages.isNotEmpty() || domains.isNotEmpty()
}

sealed interface GuideView {
    data class Found(
        val info: GuideInfo,
        val file: String,
        val content: String,
        val truncated: Boolean,
        val totalChars: Int,
    ) : GuideView

    data class Failed(val error: String, val message: String) : GuideView
}

class GuideCatalog private constructor(
    private val loader: ClassLoader,
    internal val rows: List<IndexEntry>,
    private val personal: PersonalSkills? = null,
    private val rewrite: (String) -> String = { it },
    private val plugins: PluginSkills? = null,
) {
    private class PersonalEntry(val info: GuideInfo, val body: String)

    private val bundledByKey: Map<String, IndexEntry> = rows.associateBy { "${it.kind}:${it.name}" }
    private val bundledItems: List<GuideInfo> = rows.map(::info)

    private val personalEntries: List<PersonalEntry>
        get() {
            val store = personal ?: return emptyList()
            return store.list()
                .filter { it.status == SkillStatus.active || it.status == SkillStatus.trial }
                .mapNotNull { skill -> toPersonalEntry(skill, store) }
        }

    private val pluginRefs: Map<String, com.shlok.ezer.core.engine.knowledge.GuideInfo> by lazy {
        val provider = plugins ?: return@lazy emptyMap()
        val reserved = (personalEntries.map { it.info.name } + rows.map { it.name }).toSet()
        provider.entries().filter { it.name !in reserved }.associateBy { it.name }
    }

    private val pluginItems: List<GuideInfo> by lazy {
        pluginRefs.values.map { p ->
            GuideInfo(
                kind = p.kind,
                name = p.name,
                display = p.display,
                description = p.description,
                aliases = p.aliases,
                terms = p.terms,
                files = p.files,
                apps = p.apps,
                sites = p.sites,
                indexed = p.indexed,
                imported = p.imported,
            )
        }
    }

    val items: List<GuideInfo>
        get() {
            val shadowed = personalEntries.map { it.info.name }.toSet()
            return personalEntries.map { it.info } +
                pluginItems +
                bundledItems.filter { it.kind != KnowledgeIndex.SKILL || it.name !in shadowed }
        }

    fun hasRoute(name: String, route: String): Boolean = when (route) {
        "android" -> rows.any { it.kind == KnowledgeIndex.APP && it.name == name }
        "browser" -> rows.any {
            (it.kind == KnowledgeIndex.SITE && it.name == name) ||
                (it.kind == KnowledgeIndex.APP && it.name == name && it.sites.isNotEmpty())
        }
        else -> false
    }

    fun find(
        query: String,
        kind: String? = null,
        limit: Int = FIND_LIMIT,
        minScore: Int = 0,
        among: Set<String>? = null,
    ): List<GuideInfo> {
        val tokens = query.lowercase().split(SPACE).filter { it.isNotEmpty() }
        if (tokens.isEmpty() || limit <= 0) return emptyList()
        val pool = items.asSequence()
            .filter { kind == null || it.kind == kind }
            .filter { among == null || it.kind in among }
            .toList()
        return pool.mapNotNull { item ->
            val score = score(item, tokens)
            if (score > 0 && score >= minScore) item to score else null
        }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    fun view(
        name: String,
        file: String? = null,
        note: String = UNAVAILABLE_TOOLS_NOTE,
        among: Set<String>? = null,
    ): GuideView {
        val trimmed = name.trim()
        val colon = trimmed.indexOf(':')
        val prefix = if (colon > 0) trimmed.substring(0, colon) else null
        val targetKind = prefix?.takeIf { it in ALL_KINDS }
        val targetName = if (targetKind != null) trimmed.substring(colon + 1) else trimmed

        val isSkillQuery = among == SKILL_KINDS
        val named = items.filter { it.name == targetName }
        val hits = named.filter {
            (targetKind == null || it.kind == targetKind) &&
                (among == null || it.kind in among)
        }
        if (hits.isEmpty()) {
            val code = if (among == KNOWLEDGE_KINDS) "knowledge_not_found" else "skill_not_found"
            val msg = if (isSkillQuery) {
                if (named.isNotEmpty()) {
                    "'$targetName' is App or website knowledge, not a skill; read it with knowledge_read."
                } else {
                    "No skill named '$targetName'. Use skill_search to find it."
                }
            } else {
                if (named.isNotEmpty()) {
                    "'$targetName' is a skill, not App or website knowledge; read it with skill_read."
                } else {
                    "No App or website knowledge named '$targetName'. Use knowledge_search to find it."
                }
            }
            return GuideView.Failed(code, msg)
        }
        if (hits.size > 1) {
            val code = "ambiguous_skill"
            val kinds = hits.joinToString { it.kind }
            val choices = hits.joinToString(" or ") { "${it.kind}:${it.name}" }
            return GuideView.Failed(code, "'$targetName' exists as $kinds; use $choices.")
        }
        val info = hits.single()
        val path = file?.removePrefix("./")?.takeIf { it.isNotEmpty() } ?: info.files.first()
        return when (info.kind) {
            PERSONAL_KIND -> viewPersonal(info, path, note)
            PLUGIN_KIND -> viewPlugin(info, path, note)
            else -> viewBundled(info, path, note)
        }
    }

    fun fullText(info: GuideInfo): String? = when (info.kind) {
        PERSONAL_KIND -> personalEntries.firstOrNull { it.info.name == info.name }?.body?.let(rewrite)
        PLUGIN_KIND -> pluginRefs[info.name]?.let { plugins?.read(it, info.files.first()) }
        else -> readResource("${KnowledgeIndex.dirOf(info.kind)}/${info.name}/${KnowledgeIndex.fileOf(info.kind)}")
    }

    fun scriptSource(info: GuideInfo): String = when (info.kind) {
        PLUGIN_KIND -> ""
        PERSONAL_KIND -> if (info.imported) ImportedSkillNote.scriptSource(info.name) else ""
        else -> "${KnowledgeIndex.dirOf(info.kind).substringAfterLast('/')}/${info.name}"
    }

    fun scriptFiles(): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        for (row in rows) {
            val dir = KnowledgeIndex.dirOf(row.kind)
            val prefix = "${dir.substringAfterLast('/')}/${row.name}"
            for (rel in row.files) {
                if (!rel.startsWith("scripts/")) continue
                val bytes = readBytes("$dir/${row.name}/$rel") ?: continue
                out["$prefix/$rel"] = bytes
            }
        }
        val store = personal ?: return out
        for (entry in personalEntries) {
            if (!entry.info.imported) continue
            val prefix = ImportedSkillNote.scriptSource(entry.info.name)
            for (rel in store.files(entry.info.name)) {
                val bytes = store.readFile(entry.info.name, rel) ?: continue
                out["$prefix/$rel"] = bytes
            }
        }
        return out
    }

    fun runnableScripts(): Set<String> {
        val out = LinkedHashSet<String>()
        for (row in rows) {
            val dir = KnowledgeIndex.dirOf(row.kind)
            val prefix = "${dir.substringAfterLast('/')}/${row.name}"
            val manifestText = readResource("$dir/${row.name}/scripts/manifest.json") ?: continue
            ScriptManifest.parse(manifestText)
                .filter { it.runnable }
                .forEach { out.add("$prefix/${it.file}") }
        }
        val store = personal ?: return out
        for (entry in personalEntries) {
            if (!entry.info.imported) continue
            val prefix = ImportedSkillNote.scriptSource(entry.info.name)
            val manifestBytes = store.readFile(entry.info.name, "scripts/manifest.json") ?: continue
            ScriptManifest.parse(manifestBytes.toString(Charsets.UTF_8))
                .filter { it.runnable }
                .forEach { out.add("$prefix/${it.file}") }
        }
        return out
    }

    fun hasSiteCommands(): Boolean = rows.any { it.commands.isNotEmpty() }

    fun siteCommands(host: String): List<SiteCommand> {
        val sites = rows.filter { it.kind == KnowledgeIndex.SITE && it.commands.isNotEmpty() }
        val matched = SiteMatch.best(host, sites) { it.domains }
        val out = ArrayList<SiteCommand>()
        for (row in matched) {
            val dir = "${KnowledgeIndex.dirOf(row.kind)}/${row.name}"
            for (decl in row.commands) {
                val body = readResource("$dir/${decl.file}") ?: continue
                out.add(SiteCommand(row.name, decl, body))
            }
        }
        return out
    }

    fun sitePace(host: String): String? {
        val sites = rows.filter { it.kind == KnowledgeIndex.SITE }
        return SiteMatch.best(host, sites) { it.domains }.firstNotNullOfOrNull { it.pace }
    }

    fun appPace(packageName: String): String? =
        rows.firstOrNull { it.kind == KnowledgeIndex.APP && packageName in it.packages }?.pace

    fun carefulApps(): List<String> =
        rows.filter { it.kind == KnowledgeIndex.APP && it.pace == "careful" }
            .flatMap { it.packages }
            .distinct()
            .sorted()

    fun skillPlaces(name: String): SkillPlaces {
        val skill = personal?.get(name)
            ?.takeIf { it.status == SkillStatus.active || it.status == SkillStatus.trial }
            ?: return SkillPlaces()
        val (meta, _) = FrontMatter.parse(skill.markdown)
        val rawApps = asList(meta["apps"])
        val rawSites = asList(meta["sites"])
        val rawDomains = asList(meta["domains"])
        val packages = LinkedHashSet<String>()
        val domains = LinkedHashSet<String>()

        fun addApp(row: IndexEntry) {
            packages.addAll(row.packages)
            for (s in row.sites) {
                bundledByKey["${KnowledgeIndex.SITE}:$s"]?.let { domains.addAll(it.domains) }
            }
        }

        fun addSite(row: IndexEntry) {
            domains.addAll(row.domains)
            for (a in row.apps) {
                bundledByKey["${KnowledgeIndex.APP}:$a"]?.let { packages.addAll(it.packages) }
            }
        }

        for (raw in rawApps) {
            val row = bundledByKey["${KnowledgeIndex.APP}:$raw"]
            if (row != null) addApp(row) else addRaw(raw, packages, domains)
        }
        for (raw in rawSites) {
            val row = bundledByKey["${KnowledgeIndex.SITE}:$raw"]
            if (row != null) addSite(row) else addRaw(raw, packages, domains)
        }
        for (raw in rawDomains) {
            val row = rows.firstOrNull { it.kind == KnowledgeIndex.SITE && raw in it.domains }
            if (row != null) addSite(row) else addRaw(raw, packages, domains)
        }
        return SkillPlaces(packages, domains)
    }

    private fun addRaw(raw: String, packages: MutableSet<String>, domains: MutableSet<String>) {
        if ('.' in raw && raw.none(Char::isWhitespace)) {
            packages.add(raw)
            domains.add(raw)
        }
    }

    private fun asList(value: Any?): List<String> = when (value) {
        is List<*> -> value.mapNotNull { (it as? String)?.trim()?.takeIf(String::isNotEmpty) }
        is String -> listOfNotNull(value.trim().takeIf(String::isNotEmpty))
        else -> emptyList()
    }

    private fun viewBundled(info: GuideInfo, path: String, note: String): GuideView {
        if (path !in info.files) {
            return GuideView.Failed(
                "file_not_found",
                "No file '$path' in ${info.kind}:${info.name}. Available: ${info.files.joinToString()}.",
            )
        }
        val text = readResource("${KnowledgeIndex.dirOf(info.kind)}/${info.name}/$path")
            ?: return GuideView.Failed("file_not_found", "File '$path' could not be read.")
        val body = if (path == KnowledgeIndex.fileOf(info.kind)) FrontMatter.parse(text).second else text
        return found(info, path, body, "$note\n")
    }

    private fun viewPersonal(info: GuideInfo, path: String, note: String): GuideView {
        val store = personal ?: return GuideView.Failed(
            "personal_skill_invalid",
            invalidMessage(info.name),
        )
        val skill = store.get(info.name) ?: return GuideView.Failed(
            "personal_skill_invalid",
            invalidMessage(info.name),
        )
        if (path == SKILL_FILE) {
            val body = personalEntries.firstOrNull { it.info.name == info.name }?.body
                ?: return GuideView.Failed("personal_skill_invalid", invalidMessage(info.name))
            val prefix = buildString {
                if (skill.source == TeachSkill.SOURCE) {
                    append(TeachSkill.USE_NOTE)
                    append('\n')
                }
                if (skill.status == SkillStatus.trial) {
                    append(TRIAL_NOTE)
                }
                if (info.imported) {
                    val meta = SkillMeta.of(skill.markdown)
                    append(ImportedSkillNote.note(info.name, meta, skill.origin, note == SANDBOX_TOOLS_NOTE))
                    append('\n')
                    append(ImportedSkillNote.resolvePaths(body, info.name, null))
                } else {
                    append(note)
                    append('\n')
                    append(rewrite(body))
                }
            }
            return found(info, path, prefix)
        }
        if (!info.imported) {
            return GuideView.Failed("file_not_found", "Personal skill ${info.name} has only SKILL.md.")
        }
        if (path !in info.files) {
            return GuideView.Failed(
                "file_not_found",
                "No file '$path' in personal:${info.name}. Available: ${info.files.joinToString()}.",
            )
        }
        val bytes = store.readFile(info.name, path)
            ?: return GuideView.Failed("file_not_found", "File '$path' could not be read.")
        if (isBinary(bytes)) {
            val msg = "(Binary file, ${bytes.size} bytes, at ${ImportedSkillNote.sandboxDir(info.name)}/$path; open it with a script or run_command.)"
            return GuideView.Found(info, path, msg, truncated = false, totalChars = 0)
        }
        return found(info, path, bytes.toString(Charsets.UTF_8))
    }

    private fun viewPlugin(info: GuideInfo, path: String, note: String): GuideView {
        if (path !in info.files) {
            return GuideView.Failed(
                "file_not_found",
                "No file '$path' in plugin skill ${info.name}. Available: ${info.files.joinToString()}.",
            )
        }
        val text = pluginRefs[info.name]?.let { plugins?.read(it, path) } ?: return GuideView.Failed(
            "file_not_found",
            "Plugin skill ${info.name} could not be read; the plugin may have been disabled or removed.",
        )
        val pluginId = info.name.substringBefore('/')
        return found(info, path, "(third-party plugin skill: $pluginId)\n$note\n$text")
    }

    private fun found(info: GuideInfo, file: String, full: String, prefix: String = ""): GuideView.Found {
        val truncated = full.length > VIEW_LIMIT
        val body = if (truncated) full.takeWhole(VIEW_LIMIT) + "\n…(truncated; use file_path to view the other files)" else full
        return GuideView.Found(info, file, prefix + body, truncated, full.length)
    }

    private fun toPersonalEntry(skill: PersonalSkill, store: PersonalSkills): PersonalEntry? {
        val (meta, body) = FrontMatter.parse(skill.markdown)
        val display = (meta["display"] as? String)?.takeIf { it.isNotBlank() } ?: skill.name
        val baseDesc = (meta["description"] as? String)?.takeIf { it.isNotBlank() } ?: ""
        val description = if (skill.status == SkillStatus.trial) "$TRIAL_TAG$baseDesc" else baseDesc
        val aliases = asList(meta["aliases"])
        val terms = asList(meta["terms"])
        val apps = asList(meta["apps"])
        val sites = asList(meta["sites"])
        val extraFiles = if (skill.imported) store.files(skill.name) else emptyList()
        val files = (listOf(SKILL_FILE) + extraFiles).distinct()
        val info = GuideInfo(
            kind = PERSONAL_KIND,
            name = skill.name,
            display = display,
            description = description,
            aliases = aliases,
            terms = terms,
            files = files,
            apps = apps,
            sites = sites,
            indexed = true,
            imported = skill.imported,
        )
        return PersonalEntry(info, body)
    }

    private fun score(info: GuideInfo, tokens: List<String>): Int {
        val names = (listOf(info.name, info.display) + info.aliases).map { it.lowercase() }
        val terms = info.terms.map { it.lowercase() }
        val desc = info.description.lowercase()
        var total = 0
        for (t in tokens) {
            total += when {
                t in names -> 100
                t.length == 1 && t[0].code < 128 -> 0
                names.any { it.contains(t) || (it.length >= 2 && t.contains(it)) } -> 60
                t in terms -> 50
                terms.any { it.contains(t) } -> 40
                desc.contains(t) -> 20
                else -> 0
            }
        }
        return total
    }

    private fun isBinary(bytes: ByteArray): Boolean {
        if (bytes.any { it == 0.toByte() }) return true
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
            false
        } catch (_: CharacterCodingException) {
            true
        }
    }

    private fun invalidMessage(name: String): String =
        "The user's personal skill '$name' is damaged and cannot be read; do not rely on it. The user can fix or delete it in Settings › Assistant › Skills."

    private fun readResource(path: String): String? =
        loader.getResourceAsStream(path)?.use { it.bufferedReader(Charsets.UTF_8).readText() }

    private fun readBytes(path: String): ByteArray? =
        loader.getResourceAsStream(path)?.use { it.readBytes() }

    companion object {
        private const val SKILL_FILE = "SKILL.md"
        private const val TRIAL_NOTE =
            "[Unverified personal skill draft: use it only as a trial; the result must be checked.]\n"
        private const val TRIAL_TAG = "[unverified: check the result when trying it] "
        private val SPACE = Regex("\\s+")
        private val ALL_KINDS = KNOWLEDGE_KINDS + SKILL_KINDS

        fun loadBundled(loader: ClassLoader = GuideCatalog::class.java.classLoader): GuideCatalog {
            val text = loader.getResourceAsStream(KnowledgeIndex.RESOURCE)
                ?.use { it.bufferedReader(Charsets.UTF_8).readText() }
                ?: return GuideCatalog(loader, emptyList())
            return GuideCatalog(loader, KnowledgeIndex.decode(text))
        }

        fun withPersonal(
            bundled: GuideCatalog,
            personal: PersonalSkills,
            rewrite: (String) -> String = { it },
            plugins: PluginSkills? = null,
        ): GuideCatalog = GuideCatalog(bundled.loader, bundled.rows, personal, rewrite, plugins)

        fun withPlugins(bundled: GuideCatalog, plugins: PluginSkills): GuideCatalog =
            GuideCatalog(bundled.loader, bundled.rows, bundled.personal, bundled.rewrite, plugins)

        internal fun info(row: IndexEntry): GuideInfo = GuideInfo(
            kind = row.kind,
            name = row.name,
            display = row.display,
            description = row.description,
            aliases = row.aliases,
            terms = row.terms,
            files = listOf(KnowledgeIndex.fileOf(row.kind)) + row.files,
            apps = row.apps,
            sites = row.sites,
            indexed = true,
            imported = false,
        )
    }
}
