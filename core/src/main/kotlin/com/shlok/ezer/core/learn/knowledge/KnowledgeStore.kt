package com.shlok.ezer.core.learn.knowledge

import com.shlok.ezer.core.prompt.Feedback

private val GENERIC = setOf("app", "apps", "web", "www", "site", "browser")

private val GENERIC_WORDS = setOf(
    "settings", "search", "maps", "camera", "gallery", "photos", "calendar", "clock", "weather", "music",
    "video", "files", "messages", "phone", "mail", "email", "store", "shop",
)
private val NAMING_PREFIXES = listOf("open ", "go to ", "launch ")

private val APP_KINDS = listOf(
    "app store", "play store", "browser", "wallet", "calendar", "clock", "camera", "gallery", "file manager", "themes", "cloud",
    "health", "calculator", "notes", "memo", "recorder", "game center", "phone manager", "weather",
)

class KnowledgeStore(private val bundled: List<KnowledgeEntry>, learnedNotes: Map<String, LearnedNote> = emptyMap()) {
    private val entries: List<KnowledgeEntry> = bundled.map { e ->
        val learned = learnedNotes[e.name] ?: return@map e
        e.copy(body = listOfNotNull(e.body,
            Feedback.format(if (learned.trial) "knowledge.learned_trial" else "knowledge.learned", "notes" to learned.text)).joinToString("\n\n"),
            trial = learned.trial)
    }

    
    fun builtIn(name: String): String? = bundled.firstOrNull { it.name == name && it.body != null }?.body

    private fun pick(c: List<KnowledgeEntry>): KnowledgeEntry? = c.firstOrNull { it.body != null } ?: c.firstOrNull()

    fun byPackage(pkg: String): KnowledgeEntry? = pick(entries.filter { pkg in it.packages })

    
    fun byDomain(host: String): KnowledgeEntry? = pick(SiteMatch.best(host, entries) { it.domains })

    
    fun matchTask(text: String, limit: Int = 2, installed: List<Pair<String, String>> = emptyList()): List<KnowledgeEntry> {
        val t = text.lowercase()
        val packages = installed.map { it.first }.toSet()
        val labels = installed.map { it.second.trim().lowercase() }.filter { it.length >= 2 }.distinct()
        return entries.mapNotNull { e -> score(e, t, if (e.surface == Surface.Web) APP_KINDS + labels else labels)?.let { e to it } }
            .sortedWith(compareBy({ it.first.packages.none(packages::contains) }, { it.first.body == null }, { -it.second }))
            .map { it.first }
            .distinctBy { it.service }
            .take(limit)
    }

    private fun score(e: KnowledgeEntry, text: String, followers: List<String>): Int? {
        var best = -1
        val terms = (listOf(e.display, e.name) + e.aliases).map { it.trim().lowercase() }
        val others = followers.filter { f -> terms.none { it.endsWith(f) } }
        for (x in terms) {
            if (x.length < 2 || x in GENERIC || (x.all { it.isDigit() } && x.length < 3)) continue
            val hit = if (x in GENERIC_WORDS) NAMING_PREFIXES.any { text.contains(it + x) } else containsTerm(text, x, others)
            if (hit) best = maxOf(best, x.length)
        }
        for (d in e.domains) {
            val x = d.trim().lowercase()
            if (x.length >= 3 && containsTerm(text, x)) best = maxOf(best, x.length)
        }
        return best.takeIf { it >= 0 }
    }

    private fun containsTerm(text: String, term: String, others: List<String> = emptyList()): Boolean {
        var from = 0
        while (true) {
            val i = text.indexOf(term, from)
            if (i < 0) return false
            val before = text.getOrNull(i - 1)
            val after = text.getOrNull(i + term.length)
            val leftOk = !term.first().isAsciiAlnum() || before == null || !before.isAsciiAlnum()
            val rightOk = !term.last().isAsciiAlnum() || after == null || !after.isAsciiAlnum()
            val next = (i + term.length until text.length).firstOrNull { !text[it].isWhitespace() } ?: text.length
            val namesOther = others.any { startsWithWord(text, it, next) }
            if (leftOk && rightOk && !namesOther) return true
            from = i + 1
        }
    }

    private fun startsWithWord(text: String, word: String, at: Int) =
        text.startsWith(word, at) && (!word.last().isAsciiAlnum() || text.getOrNull(at + word.length)?.isAsciiAlnum() != true)

    private fun Char.isAsciiAlnum() = this in 'a'..'z' || this in '0'..'9'

    companion object {
        
        fun loadBundled(loader: ClassLoader = KnowledgeStore::class.java.classLoader): List<KnowledgeEntry> {
            val catalog = GuideCatalog.loadBundled(loader)
            val infos = catalog.items.associateBy { it.kind to it.name }
            val siteDomains = catalog.rows.filter { it.kind == KnowledgeIndex.SITE }.associate { it.name to it.domains }
            return catalog.rows.filter { it.kind == KnowledgeIndex.APP || it.kind == KnowledgeIndex.SITE }.map { e ->
                val app = e.kind == KnowledgeIndex.APP
                KnowledgeEntry(
                    name = e.name, display = e.display, surface = if (app) Surface.Android else Surface.Web,
                    packages = e.packages, domains = e.domains, aliases = e.aliases,
                    open = e.open, description = e.description,
                    body = catalog.fullText(infos.getValue(e.kind to e.name))?.trim()?.ifEmpty { null },
                    packageAliases = e.packageAliases,
                    links = e.links.map { raw -> raw.split('|').map(String::trim).let { Link(it[0], it[1], it.getOrNull(2)) } },
                    related = if (app) e.sites else e.apps,
                    webDomains = if (app) e.sites.flatMap { siteDomains[it].orEmpty() }.distinct() else emptyList(),
                    commands = e.commands,
                )
            }
        }
    }
}
