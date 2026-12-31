package com.shlok.ezer.core.engine.knowledge

import com.shlok.ezer.core.engine.skills.PersonalSkills
import com.shlok.ezer.core.engine.tool.LinkRules
import java.io.File
import kotlin.system.exitProcess
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class IndexEntry(
    val kind: String,
    val name: String,
    val display: String,
    val description: String,
    val packages: List<String> = emptyList(),
    val domains: List<String> = emptyList(),
    val aliases: List<String> = emptyList(),
    val terms: List<String> = emptyList(),
    val apps: List<String> = emptyList(),
    val sites: List<String> = emptyList(),
    val open: String? = null,
    val mode: String? = null,
    val pace: String? = null,
    val links: List<String> = emptyList(),
    val packageAliases: Map<String, String> = emptyMap(),
    val files: List<String> = emptyList(),
    val commands: List<SiteCommandDecl> = emptyList(),
)

object KnowledgeIndex {
    const val RESOURCE = "knowledge/index.json"
    const val BODY_LIMIT = 4000
    const val DESCRIPTION_LIMIT = 120
    const val APP = "app"
    const val SITE = "site"
    const val SKILL = "skill"

    val KINDS: List<String> = listOf(APP, SITE, SKILL)
    val KEYS: Set<String> = setOf(
        "name", "display", "description", "packages", "domains", "aliases",
        "terms", "apps", "sites", "open", "mode", "pace", "links",
        "package_aliases", "assistant", "assistant_entries", "assistant_wait_ms",
    )
    val PACES: Set<String> = setOf("careful")

    private val DOMAIN = Regex("[a-z0-9]+(?:-[a-z0-9]+)*(?:\\.[a-z0-9]+(?:-[a-z0-9]+)*)+")
    private val REF = Regex("references/[A-Za-z0-9_./-]*[A-Za-z0-9_/-]")
    private val ENTRY_REF = Regex("\\b(app|site|skill):([a-z0-9](?:[a-z0-9.-]*[a-z0-9])?)")

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        prettyPrint = true
        prettyPrintIndent = " "
    }

    class Result(val entries: List<IndexEntry>, val errors: List<String>)

    fun dirOf(kind: String): String = when (kind) {
        APP -> "knowledge/apps"
        SITE -> "knowledge/sites"
        else -> "skills"
    }

    fun fileOf(kind: String): String = when (kind) {
        APP -> "APP.md"
        SITE -> "SITE.md"
        else -> "SKILL.md"
    }

    fun encode(entries: List<IndexEntry>): String = json.encodeToString(entries) + "\n"

    fun decode(text: String): List<IndexEntry> = json.decodeFromString(text)

    fun build(root: File): Result {
        val entries = ArrayList<IndexEntry>()
        val errors = ArrayList<String>()
        val dirs = HashMap<String, File>()

        for (kind in KINDS) {
            val base = File(root, dirOf(kind))
            val subdirs = base.listFiles { f -> f.isDirectory }?.sortedBy { it.name } ?: continue
            for (dir in subdirs) {
                val entry = parse(kind, dir, errors) ?: continue
                entries.add(entry)
                dirs[keyOf(entry)] = dir
            }
        }

        val byKey = entries.associateBy(::keyOf)
        val byName = entries.groupBy { it.name }
        byName.filter { it.value.size > 1 }.forEach { (n, list) ->
            errors.add("Duplicate name $n: ${list.joinToString { where(it) }}")
        }

        val pkgOwners = HashMap<String, MutableList<IndexEntry>>()
        val domOwners = HashMap<String, MutableList<IndexEntry>>()
        for (e in entries) {
            if (e.kind == APP) {
                e.packages.forEach { pkgOwners.getOrPut(it) { ArrayList() }.add(e) }
            }
            if (e.kind == SITE) {
                e.domains.forEach { domOwners.getOrPut(it) { ArrayList() }.add(e) }
            }
        }
        pkgOwners.filter { it.value.size > 1 }.forEach { (p, list) ->
            errors.add("Package $p is declared by several apps: ${list.joinToString { where(it) }}")
        }
        domOwners.filter { it.value.size > 1 }.forEach { (d, list) ->
            errors.add("Domain $d is declared by several sites: ${list.joinToString { where(it) }}")
        }

        for (e in entries) {
            for (s in e.sites) {
                val target = byKey["$SITE:$s"]
                if (target == null) {
                    errors.add("${where(e)}: site $s listed in sites does not exist")
                } else if (e.kind == APP && e.name !in target.apps) {
                    errors.add("${where(target)}: apps is missing ${e.name} (${where(e)} links to it)")
                }
            }
            for (a in e.apps) {
                val target = byKey["$APP:$a"]
                if (target == null) {
                    errors.add("${where(e)}: app $a listed in apps does not exist")
                } else if (e.kind == SITE && e.name !in target.sites) {
                    errors.add("${where(target)}: sites is missing ${e.name} (${where(e)} links to it)")
                }
            }
        }

        for (e in entries) {
            val dir = dirs[keyOf(e)] ?: continue
            val mdFiles = listOf(fileOf(e.kind)) + e.files.filter { it.endsWith(".md") }
            for (rel in mdFiles) {
                val file = File(dir, rel)
                if (!file.isFile) continue
                val text = file.readText()
                for (line in text.lineSequence()) {
                    val named = ArrayList<String>()
                    for (m in ENTRY_REF.findAll(line)) {
                        val k = m.groupValues[1]
                        val n = m.groupValues[2]
                        val refKey = "$k:$n"
                        named.add(refKey)
                        if (refKey !in byKey) {
                            errors.add("${where(e)}/$rel: referenced $k:$n does not exist")
                        }
                    }
                    val target = named.singleOrNull()?.let(byKey::get) ?: e
                    val targetDir = dirs[keyOf(target)] ?: continue
                    for (m in REF.findAll(line)) {
                        val refPath = m.value
                        if (!File(targetDir, refPath).isFile) {
                            errors.add("${where(e)}/$rel: attachment $refPath does not exist in ${where(target)}")
                        }
                    }
                }
            }
            val manifestFile = File(dir, "scripts/manifest.json")
            if (manifestFile.isFile) {
                val manifest = ScriptManifest.parse(manifestFile.readText())
                manifest.filter { it.runnable }.forEach { sc ->
                    if (!File(dir, sc.file).isFile) {
                        errors.add("${where(e)}: ${sc.file}, marked runnable in the manifest, does not exist")
                    }
                }
            }
            for (rel in mdFiles + e.files.filterNot { it.endsWith(".md") }) {
                if (rel.substringAfterLast('/') == "LICENSE.md") continue
                val f = File(dir, rel)
                if (f.isFile && f.readText().contains("/Users/")) {
                    errors.add("${where(e)}/$rel: contains a local machine path")
                }
            }
        }

        val sorted = entries.sortedWith(compareBy({ KINDS.indexOf(it.kind) }, { it.name }))
        return Result(sorted, errors)
    }

    private fun parse(kind: String, dir: File, errors: MutableList<String>): IndexEntry? {
        val mainFile = File(dir, fileOf(kind))
        val prefix = "${dirOf(kind)}/${dir.name}"
        fun e(msg: String) {
            errors.add("$prefix: $msg")
        }
        if (!mainFile.isFile) {
            e("missing ${fileOf(kind)}")
            return null
        }
        val rawText = mainFile.readText()
        val (meta, body) = FrontMatter.parse(rawText)
        if (meta.isEmpty()) {
            e("Missing header (metadata wrapped in ---)")
            return null
        }
        val startErrors = errors.size
        meta.keys.filter { it !in KEYS }.forEach { e("Unknown header key $it") }
        if (kind != SKILL && "terms" in meta) {
            e("Only skills may use terms; apps and sites use aliases")
        }

        val name = (meta["name"] as? String).orEmpty()
        when {
            name.isEmpty() -> e("Missing name")
            name != dir.name -> e("name ($name) must match the directory name (${dir.name})")
            kind == SITE && !DOMAIN.matches(name) -> e("A site directory name must be its primary domain (lowercase)")
            kind != SITE && !PersonalSkills.NAME.matches(name) -> e("Names may only use lowercase letters, digits and hyphens")
        }

        val description = (meta["description"] as? String).orEmpty()
        when {
            description.isEmpty() -> e("Missing description")
            description.codePointCount(0, description.length) > DESCRIPTION_LIMIT -> e("description exceeds 120 characters")
        }

        val display = (meta["display"] as? String).orEmpty()
        if (display.isEmpty()) e("Missing display")

        if (body.isBlank()) {
            e("Body is empty")
        } else if (kind != SKILL && body.length > BODY_LIMIT) {
            e("Body is ${body.length} characters, over 4000; put long material in attachments")
        }

        val packages = stringList(meta["packages"])
        val domains = stringList(meta["domains"]).map { it.lowercase().removePrefix("www.") }
        val aliases = stringList(meta["aliases"])
        val terms = stringList(meta["terms"])
        val apps = stringList(meta["apps"])
        val sites = stringList(meta["sites"])
        val open = (meta["open"] as? String)?.takeIf { it.isNotEmpty() }
        val mode = (meta["mode"] as? String)?.takeIf { it.isNotEmpty() }
        val pace = (meta["pace"] as? String)?.takeIf { it.isNotEmpty() }

        if (kind == APP) {
            if (packages.isEmpty()) e("Missing packages")
            if (open == null) e("Missing open")
        }
        if (kind == SITE) {
            if (domains.isEmpty()) {
                e("Missing domains")
            } else if (name.isNotEmpty() && name !in domains) {
                e("The directory name ($name) must be listed in domains")
            }
            if (mode != "desktop" && mode != "mobile") e("mode must be desktop or mobile")
        }
        if (pace != null) {
            if (kind == SKILL) {
                e("Only apps and sites may set pace")
            } else if (pace !in PACES) {
                e("pace must be one of careful")
            }
        }

        val links = stringList(meta["links"])
        for (raw in links) {
            val parts = raw.split('|').map { it.trim() }
            if (parts.size !in 2..3 || parts.any { it.isEmpty() }) {
                e("Each links entry must be \"name | uri\" or \"name | uri | package\": $raw")
            } else {
                val pkg = parts.getOrNull(2)
                LinkRules.check(null, parts[1], pkg)?.let {
                    e("links entry ${parts[1]} is not allowed: $it")
                }
            }
        }

        val packageAliases = LinkedHashMap<String, String>()
        for (raw in stringList(meta["package_aliases"])) {
            val parts = raw.split('|').map { it.trim() }
            if (parts.size != 2 || parts.any { it.isEmpty() } || parts[1] !in packages) {
                e("Each package_aliases entry must be \"alias | package\", with the package listed in packages: $raw")
            } else {
                packageAliases[parts[0]] = parts[1]
            }
        }

        val commands = commands(kind, dir, prefix, errors)
        val files = dir.walkTopDown()
            .filter { it.isFile }
            .map { it.relativeTo(dir).invariantSeparatorsPath }
            .filter { it != fileOf(kind) }
            .sorted()
            .toList()

        if (errors.size != startErrors) return null
        return IndexEntry(
            kind = kind,
            name = name,
            display = display,
            description = description,
            packages = packages,
            domains = domains,
            aliases = aliases,
            terms = terms,
            apps = apps,
            sites = sites,
            open = open,
            mode = mode,
            pace = pace,
            links = links,
            packageAliases = packageAliases,
            files = files,
            commands = commands,
        )
    }

    private fun commands(
        kind: String,
        dir: File,
        prefix: String,
        errors: MutableList<String>,
    ): List<SiteCommandDecl> {
        val scriptsDir = File(dir, "scripts")
        val jsFiles = scriptsDir.listFiles { f -> f.isFile && f.name.endsWith(".js") }?.sortedBy { it.name }
            ?: return emptyList()
        val manifestFile = File(scriptsDir, "manifest.json")
        val inManifest = if (manifestFile.isFile) {
            ScriptManifest.parse(manifestFile.readText()).map { it.file }.toSet()
        } else {
            emptySet()
        }
        val out = ArrayList<SiteCommandDecl>()
        val seen = HashSet<String>()
        for (f in jsFiles) {
            val rel = "scripts/${f.name}"
            val fullRel = "$prefix/$rel"
            val text = f.readText()
            val hasMark = SiteCommandFile.isCommand(text)
            val listed = rel in inManifest
            when {
                listed && hasMark -> {
                    errors.add("$fullRel is listed in scripts/manifest.json and also has a site command header")
                    continue
                }
                !listed && !hasMark && kind == SITE -> {
                    errors.add("$fullRel is not in scripts/manifest.json and has no site command header (/* ezer-command)")
                    continue
                }
                hasMark && kind != SITE -> {
                    errors.add("$fullRel: site commands may only live in site knowledge")
                    continue
                }
                !hasMark -> continue
            }
            val parsed = SiteCommandFile.parse(rel, text)
            parsed.errors.forEach { errors.add("$fullRel: $it") }
            val decl = parsed.decl ?: continue
            if (!seen.add(decl.name)) {
                errors.add("Duplicate site command ${decl.name}")
            } else {
                out.add(decl)
            }
        }
        return out
    }

    private fun stringList(raw: Any?): List<String> = when (raw) {
        is List<*> -> raw.filterIsInstance<String>().map { it.trim() }.filter { it.isNotEmpty() }
        is String -> listOf(raw.trim()).filter { it.isNotEmpty() }
        else -> emptyList()
    }

    private fun keyOf(e: IndexEntry): String = "${e.kind}:${e.name}"

    private fun where(e: IndexEntry): String = "${dirOf(e.kind)}/${e.name}"

    @JvmStatic
    fun main(args: Array<String>) {
        require(args.size >= 2) { "Usage: KnowledgeIndex <root> <output>" }
        val result = build(File(args[0]))
        if (result.errors.isNotEmpty()) {
            result.errors.forEach { System.err.println(it) }
            exitProcess(1)
        }
        val out = File(args[1])
        out.parentFile?.mkdirs()
        out.writeText(encode(result.entries))
    }
}
