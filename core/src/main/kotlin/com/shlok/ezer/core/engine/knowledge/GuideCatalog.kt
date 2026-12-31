package com.shlok.ezer.core.engine.knowledge

import com.shlok.ezer.core.engine.skills.ImportedSkillNote
import com.shlok.ezer.core.engine.skills.PLUGIN_KIND
import com.shlok.ezer.core.engine.skills.PersonalSkill
import com.shlok.ezer.core.engine.skills.PersonalSkills
import com.shlok.ezer.core.engine.skills.PluginSkills
import com.shlok.ezer.core.engine.skills.SkillMeta
import com.shlok.ezer.core.engine.skills.SkillStatus
import com.shlok.ezer.core.engine.teach.TeachSkill
import com.shlok.ezer.core.engine.model.takeWhole
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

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
    /** A skill of the user, with the text a task gets. Without a text the skill is damaged. */
    private class Own(val info: GuideInfo, val text: String?)

    private val bundled: List<GuideInfo> = rows.map(::info)
    private val apps = rows.filter { it.kind == KnowledgeIndex.APP }
    private val sites = rows.filter { it.kind == KnowledgeIndex.SITE }

    /** Read each time: a task can save or change a skill while it runs. The user's own come first and hide others of the same name. */
    val items: List<GuideInfo>
        get() {
            val own = own().map { it.info }
            val taken = own.mapTo(HashSet()) { it.name }
            val shipped = bundled.filterNot { it.name in taken }
            shipped.forEach { taken += it.name }
            return own + plugins?.entries().orEmpty().filterNot { it.name in taken } + shipped
        }

    /** Whether a way to use [name] is written down, for the app ("android") or its site ("browser"). */
    fun hasRoute(name: String, route: String): Boolean = when (route) {
        "android" -> apps.any { it.name == name }
        "browser" -> sites.any { it.name == name } || apps.any { it.name == name && it.sites.isNotEmpty() }
        else -> false
    }

    fun find(query: String, kind: String? = null, limit: Int = FIND_LIMIT, minScore: Int = 0, among: Set<String>? = null): List<GuideInfo> {
        val words = query.lowercase().split(SPACE).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return items.filter { (kind == null || it.kind == kind) && (among == null || it.kind in among) }
            .map { it to score(it, words) }
            .filter { (_, score) -> score > 0 && score >= minScore }
            .sortedByDescending { it.second }.take(limit).map { it.first }
    }

    private fun score(info: GuideInfo, words: List<String>): Int {
        val names = (listOf(info.name, info.display) + info.aliases).map { it.lowercase() }
        val terms = info.terms.map { it.lowercase() }
        val description = info.description.lowercase()
        return words.sumOf { word ->
            when {
                word in names -> 100
                word.length == 1 && word[0].code < 128 -> 0
                names.any { word in it || it.length >= 2 && it in word } -> 60
                word in terms -> 50
                terms.any { word in it } -> 40
                word in description -> 20
                else -> 0
            }.toInt()
        }
    }

    /** Reads a guide by "name" or "kind:name". [among] says whether it was asked for as a skill or as knowledge of an app or site. */
    fun view(name: String, file: String? = null, note: String = UNAVAILABLE_TOOLS_NOTE, among: Set<String>? = null): GuideView {
        val asked = name.trim()
        val kind = asked.substringBefore(':', "").takeIf { it in KNOWLEDGE_KINDS || it in SKILL_KINDS }
        val named = items.filter { it.name == (if (kind == null) asked else asked.substringAfter(':')) && (kind == null || it.kind == kind) }
        val fitting = named.filter { among == null || it.kind in among }
        val knowledge = among == KNOWLEDGE_KINDS
        if (fitting.isEmpty()) return notFound(asked, knowledge, otherKind = named.isNotEmpty())
        if (fitting.size > 1) return GuideView.Failed(
            if (knowledge) "ambiguous_name" else "ambiguous_skill",
            "'$asked' exists as ${fitting.joinToString { it.kind }}; use ${fitting.joinToString(" or ") { "${it.kind}:${it.name}" }}.",
        )
        val info = fitting.single()
        val main = info.files.first()
        val path = file?.trim().orEmpty().ifEmpty { main }.removePrefix("./")
        return when (info.kind) {
            PERSONAL_KIND -> viewOwn(info, path, note)
            PLUGIN_KIND -> viewPlugin(info, path, note)
            else -> viewBundled(info, path, note)
        }
    }

    private fun notFound(asked: String, knowledge: Boolean, otherKind: Boolean) = GuideView.Failed(
        if (knowledge) "knowledge_not_found" else "skill_not_found",
        when {
            knowledge && otherKind -> "'$asked' is a skill, not App or website knowledge; read it with skill_read."
            knowledge -> "No App or website knowledge named '$asked'. Use knowledge_search to find it."
            otherKind -> "'$asked' is App or website knowledge, not a skill; read it with knowledge_read."
            else -> "No skill named '$asked'. Use skill_search to find it."
        },
    )

    private fun viewBundled(info: GuideInfo, path: String, note: String): GuideView {
        if (path !in info.files) return noFile("${info.kind}:${info.name}", path, info)
        val text = document(info, path) ?: return unreadable(path)
        return found(info, path, text, "\n…(truncated; use file_path to view the other files)", before = "$note\n")
    }

    private fun viewPlugin(info: GuideInfo, path: String, note: String): GuideView {
        if (path !in info.files) return noFile("plugin skill ${info.name}", path, info)
        val text = plugins?.read(info, path)
            ?: return GuideView.Failed(NO_FILE, "Plugin skill ${info.name} could not be read; the plugin may have been disabled or removed.")
        return found(info, path, "(third-party plugin skill: ${info.name.substringBefore('/')})\n$note\n$text")
    }

    private fun viewOwn(info: GuideInfo, path: String, note: String): GuideView {
        if (path !in info.files) {
            return if (info.files.size > 1) noFile("$PERSONAL_KIND:${info.name}", path, info)
            else GuideView.Failed(NO_FILE, "Personal skill ${info.name} has only $SKILL_FILE.")
        }
        if (path != SKILL_FILE) return viewOwnFile(info, path)
        val skill = personal?.get(info.name)
        val text = own().firstOrNull { it.info.name == info.name }?.text
        if (skill == null || text == null) return GuideView.Failed(
            "personal_skill_invalid",
            "The user's personal skill '${info.name}' is damaged and cannot be read; do not rely on it. The user can fix or delete it in Settings › Assistant › Skills.",
        )
        if (!info.imported || !skill.standardImport) return found(info, SKILL_FILE, text)
        val meta = SkillMeta.of(skill.markdown)
        val about = ImportedSkillNote.note(info.name, meta, skill.origin, sandbox = note == SANDBOX_TOOLS_NOTE)
        return found(info, SKILL_FILE, about + "\n" + ImportedSkillNote.resolvePaths(text, info.name, meta.name))
    }

    private fun viewOwnFile(info: GuideInfo, path: String): GuideView {
        val bytes = personal?.readFile(info.name, path) ?: return unreadable(path)
        val place = "${ImportedSkillNote.sandboxDir(info.name)}/$path"
        val text = text(bytes)
            ?: return GuideView.Found(info, path, "(Binary file, ${bytes.size} bytes, at $place; open it with a script or run_command.)", truncated = false, totalChars = 0)
        return found(info, path, text, "\n…(truncated; read the rest with read_file at $place)")
    }

    /** The bytes as text. Null when they are none. */
    private fun text(bytes: ByteArray): String? = try {
        if (bytes.any { it == 0.toByte() }) null else Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        null
    }

    private fun found(info: GuideInfo, path: String, text: String, more: String = "\n…(truncated)", before: String = ""): GuideView.Found {
        val cut = text.length > VIEW_LIMIT
        return GuideView.Found(info, path, before + if (cut) text.takeWhole(VIEW_LIMIT) + more else text, cut, text.length)
    }

    private fun noFile(owner: String, path: String, info: GuideInfo) =
        GuideView.Failed(NO_FILE, "No file '$path' in $owner. Available: ${info.files.joinToString()}.")

    private fun unreadable(path: String) = GuideView.Failed(NO_FILE, "File '$path' could not be read.")

    fun fullText(info: GuideInfo): String? = when (info.kind) {
        PERSONAL_KIND -> own().firstOrNull { it.info.name == info.name }?.text
        PLUGIN_KIND -> plugins?.read(info, info.files.first())
        else -> document(info, KnowledgeIndex.fileOf(info.kind))
    }

    /** The "source" a script of this guide is run with. Empty when it has none. */
    fun scriptSource(info: GuideInfo): String = when (info.kind) {
        PLUGIN_KIND -> ""
        PERSONAL_KIND -> if (info.imported && personal?.get(info.name)?.standardImport == true) ImportedSkillNote.scriptSource(info.name) else ""
        else -> folder(info).split('/').takeLast(2).joinToString("/")
    }

    /** The scripts that come with the app, by their path in the sandbox. Only what a manifest names is handed out. */
    fun scriptFiles(): Map<String, ByteArray> = buildMap {
        for ((info, manifest) in manifests()) {
            for (path in listOf(MANIFEST) + manifest.map { it.file }) resource("${folder(info)}/$path")?.let { put("${scriptSource(info)}/$path", it) }
        }
    }.toSortedMap()

    fun runnableScripts(): Set<String> = manifests().flatMap { (info, manifest) ->
        manifest.filter { it.runnable && ScriptManifest.interpreterFor(it.file) != null }.map { "${scriptSource(info)}/${it.file}" }
    }.toSortedSet()

    private fun manifests(): List<Pair<GuideInfo, List<ScriptEntry>>> =
        bundled.mapNotNull { info -> resource("${folder(info)}/$MANIFEST")?.let { info to ScriptManifest.parse(it.toString(Charsets.UTF_8)) } }

    fun hasSiteCommands(): Boolean = sites.any { it.commands.isNotEmpty() }

    fun siteCommands(host: String): List<SiteCommand> {
        val site = siteOf(host) ?: return emptyList()
        return site.commands.mapNotNull { command ->
            val source = resource("${folder(info(site))}/${command.file}") ?: return@mapNotNull null
            SiteCommand(site.name, command, SiteCommandFile.parse(command.file, source.toString(Charsets.UTF_8)).body)
        }
    }

    fun sitePace(host: String): String? = siteOf(host)?.pace

    private fun siteOf(host: String): IndexEntry? = SiteMatch.best(host, sites) { it.domains }.firstOrNull()

    fun appPace(packageName: String): String? = apps.firstOrNull { packageName in it.packages }?.pace

    fun carefulApps(): List<String> = apps.filter { it.pace == "careful" }.flatMap { it.packages }.sorted()

    /** The apps and sites a skill of the user is for, each with the other half of the same service. Null when there is no such skill in use. */
    fun skillPlaces(name: String): SkillPlaces? {
        val skill = personal?.get(name)?.takeIf(::usable) ?: return null
        val fields = FrontMatter.parse(skill.markdown).first
        val entries = PLACE_FIELDS.flatMap { fields.many(it) }
        val named = entries.map { entry -> entry to rows.filter { it.kind != KnowledgeIndex.SKILL && it.goesBy(entry) } }
        val ofApps = named.flatMap { it.second }.filter { it.kind == KnowledgeIndex.APP }.toMutableSet()
        val ofSites = named.flatMap { it.second }.filter { it.kind == KnowledgeIndex.SITE }.toMutableSet()
        ofApps += ofSites.flatMap { it.apps }.flatMap { app -> apps.filter { it.goesBy(app) } }
        ofSites += ofApps.flatMap { it.sites }.flatMap { site -> sites.filter { it.goesBy(site) } }
        val unknown = named.filter { (entry, rows) -> rows.isEmpty() && '.' in entry && entry.none(Char::isWhitespace) }.map { it.first }
        return SkillPlaces(ofApps.flatMap { it.packages }.toSet() + unknown, ofSites.flatMap { it.domains }.toSet() + unknown)
    }

    private fun IndexEntry.goesBy(entry: String) =
        entry in packages || (listOf(name) + aliases + domains).any { it.equals(entry, ignoreCase = true) }

    private fun usable(skill: PersonalSkill) = skill.status == SkillStatus.active || skill.status == SkillStatus.trial

    private fun own(): List<Own> = personal?.list().orEmpty().filter(::usable).map { if (it.standardImport) ownImported(it) else ownWritten(it) }

    private fun ownImported(skill: PersonalSkill): Own {
        val meta = SkillMeta.of(skill.markdown)
        val trial = skill.status == SkillStatus.trial
        val info = GuideInfo(
            kind = PERSONAL_KIND,
            name = skill.name,
            display = skill.origin?.display ?: meta.display ?: meta.name ?: skill.name,
            description = (if (trial) TRIAL_TAG else "") + meta.summary,
            aliases = meta.aliases,
            terms = emptyList(),
            files = listOf(SKILL_FILE) + personal?.files(skill.name).orEmpty(),
            indexed = skill.origin?.manualOnly != true && !meta.manualOnly,
            imported = true,
        )
        val text = rewrite(meta.body).takeIf { it.isNotBlank() || meta.description.isNotBlank() }
        return Own(info, text?.let { (if (trial) TRIAL_NOTE else "") + it })
    }

    private fun ownWritten(skill: PersonalSkill): Own {
        val (fields, written) = FrontMatter.parse(skill.markdown)
        val text = rewrite(written)
        val trial = skill.status == SkillStatus.trial
        val shown = TeachSkill.isDemonstrated(skill)
        val domains = fields.many("domains")
        val info = GuideInfo(
            kind = PERSONAL_KIND,
            name = skill.name,
            display = (fields["display"] as? String).orEmpty().ifEmpty { skill.name },
            description = (if (trial) TRIAL_TAG else "") + (if (shown) TeachSkill.INDEX_NOTE else "") + (fields["description"] as? String).orEmpty(),
            aliases = fields.many("aliases"),
            terms = fields.many("apps") + domains,
            files = listOf(SKILL_FILE),
            apps = fields.many("apps"),
            sites = fields.many("sites") + domains,
            imported = skill.imported,
        )
        val whole = fields["name"] == skill.name && text.isNotBlank()
        return Own(info, if (whole) (if (shown) TeachSkill.USE_NOTE + "\n" else "") + (if (trial) TRIAL_NOTE else "") + text else null)
    }

    private fun Map<String, Any>.many(key: String): List<String> = when (val value = this[key]) {
        is List<*> -> value.filterIsInstance<String>()
        is String -> listOf(value).filter { it.isNotEmpty() }
        else -> emptyList()
    }

    private fun folder(info: GuideInfo) = "${KnowledgeIndex.dirOf(info.kind)}/${info.name}"

    /** A text that comes with the app, without its header. */
    private fun document(info: GuideInfo, path: String): String? =
        resource("${folder(info)}/$path")?.let { FrontMatter.parse(it.toString(Charsets.UTF_8)).second }

    private fun resource(path: String): ByteArray? = loader.getResourceAsStream(path)?.use { it.readBytes() }

    companion object {
        private const val SKILL_FILE = "SKILL.md"
        private const val MANIFEST = "scripts/manifest.json"
        private const val NO_FILE = "file_not_found"
        private const val TRIAL_NOTE = "[Unverified personal skill draft: use it only as a trial; the result must be checked.]\n"
        private const val TRIAL_TAG = "[unverified: check the result when trying it] "
        private val PLACE_FIELDS = listOf("apps", "sites", "domains")
        private val SPACE = Regex("\\s+")

        fun loadBundled(loader: ClassLoader = GuideCatalog::class.java.classLoader): GuideCatalog {
            val index = loader.getResourceAsStream(KnowledgeIndex.RESOURCE)?.use { it.readBytes().toString(Charsets.UTF_8) }
            return GuideCatalog(loader, index?.let(KnowledgeIndex::decode).orEmpty())
        }

        fun withPersonal(bundled: GuideCatalog, personal: PersonalSkills, rewrite: (String) -> String = { it }, plugins: PluginSkills? = null): GuideCatalog =
            GuideCatalog(bundled.loader, bundled.rows, personal, rewrite, plugins)

        fun withPlugins(bundled: GuideCatalog, plugins: PluginSkills): GuideCatalog = GuideCatalog(bundled.loader, bundled.rows, plugins = plugins)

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
        )
    }
}
