package com.shlok.ezer.core.engine.knowledge

import com.shlok.ezer.core.prompt.Feedback

class KnowledgeStore(
    bundled: List<KnowledgeEntry>,
    learnedNotes: Map<String, LearnedNote> = emptyMap(),
) {
    private val bundledByName: Map<String, KnowledgeEntry> = bundled.associateBy { it.name }
    private val entries: List<KnowledgeEntry> = bundled.map { entry ->
        val learned = learnedNotes[entry.name] ?: return@map entry
        val key = if (learned.trial) "knowledge.learned_trial" else "knowledge.learned"
        val note = Feedback.format(key, "notes" to learned.text)
        val mergedBody = listOfNotNull(entry.body?.takeIf { it.isNotBlank() }, note).joinToString("\n\n")
        entry.copy(body = mergedBody, trial = learned.trial)
    }

    fun builtIn(name: String): String? = bundledByName[name]?.body

    fun byPackage(pkg: String): KnowledgeEntry? {
        val matches = entries.filter { pkg in it.packages }
        return matches.firstOrNull { it.body != null } ?: matches.firstOrNull()
    }

    fun byDomain(host: String): KnowledgeEntry? {
        val matches = SiteMatch.best(host, entries) { it.domains }
        return matches.firstOrNull { it.body != null } ?: matches.firstOrNull()
    }

    fun matchTask(
        text: String,
        limit: Int = 2,
        installed: List<Pair<String, String>> = emptyList(),
    ): List<KnowledgeEntry> {
        if (limit <= 0 || text.isBlank()) return emptyList()
        val lower = text.lowercase()
        val packages = installed.map { it.second }.toSet()
        val labels = installed.map { it.first.trim().lowercase() }.filter { it.length >= 2 }.distinct()

        val scored = entries.mapNotNull { entry ->
            val score = score(entry, lower, labels)
            if (score > 0) entry to score else null
        }
        return scored.sortedWith(
            compareBy<Pair<KnowledgeEntry, Int>> { it.first.packages.none(packages::contains) }
                .thenBy { it.first.body == null }
                .thenByDescending { it.second },
        )
            .distinctBy { it.first.service }
            .take(limit)
            .map { it.first }
    }

    private fun score(entry: KnowledgeEntry, lower: String, labels: List<String>): Int {
        val terms = (listOf(entry.display, entry.name) + entry.aliases)
            .map { it.trim().lowercase() }
            .filter { it.length >= 2 && it !in GENERIC && !(it.length <= 2 && it.all(Char::isDigit)) }
        val followers = if (entry.surface == Surface.Web) APP_KINDS + labels else labels
        val others = followers.filter { f -> terms.none { it.endsWith(f) } }

        var best = 0
        for (term in terms) {
            if (matchTerm(lower, term, isGeneric = term in GENERIC_WORDS, others = others)) {
                if (term.length > best) best = term.length
            }
        }
        for (domain in entry.domains) {
            val d = domain.lowercase()
            if (d.length >= 3 && containsBoundary(lower, d) && d.length > best) {
                best = d.length
            }
        }
        return best
    }

    private fun matchTerm(
        lower: String,
        term: String,
        isGeneric: Boolean,
        others: List<String>,
    ): Boolean {
        var from = 0
        while (from <= lower.length - term.length) {
            val idx = lower.indexOf(term, from)
            if (idx < 0) return false
            val end = idx + term.length
            val leftOk = idx == 0 || !isAsciiAlnum(lower[idx - 1])
            val rightOk = end == lower.length || !isAsciiAlnum(lower[end])
            if (leftOk && rightOk) {
                val prefixOk = !isGeneric || NAMING_PREFIXES.any { p ->
                    lower.substring(0, idx).endsWith(p)
                }
                val after = lower.substring(end).trimStart()
                val followerOk = others.none { f ->
                    after.startsWith(f) && (after.length == f.length || !isAsciiAlnum(after[f.length]))
                }
                if (prefixOk && followerOk) return true
            }
            from = idx + 1
        }
        return false
    }

    private fun containsBoundary(lower: String, needle: String): Boolean {
        var from = 0
        while (from <= lower.length - needle.length) {
            val idx = lower.indexOf(needle, from)
            if (idx < 0) return false
            val end = idx + needle.length
            val leftOk = idx == 0 || !isAsciiAlnum(lower[idx - 1])
            val rightOk = end == lower.length || !isAsciiAlnum(lower[end])
            if (leftOk && rightOk) return true
            from = idx + 1
        }
        return false
    }

    private fun isAsciiAlnum(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'

    companion object {
        private val GENERIC = setOf("app", "apps", "web", "www", "site", "browser")
        private val GENERIC_WORDS = setOf(
            "settings", "search", "maps", "camera", "gallery", "photos", "calendar",
            "clock", "weather", "music", "video", "files", "messages", "phone",
            "mail", "email", "store", "shop",
        )
        private val NAMING_PREFIXES = listOf("open ", "go to ", "launch ")
        private val APP_KINDS = listOf(
            "app store", "play store", "browser", "wallet", "calendar", "clock",
            "camera", "gallery", "file manager", "themes", "cloud", "health",
            "calculator", "notes", "memo", "recorder", "game center",
            "phone manager", "weather",
        )

        fun loadBundled(loader: ClassLoader = KnowledgeStore::class.java.classLoader): List<KnowledgeEntry> {
            val catalog = GuideCatalog.loadBundled(loader)
            val rows = catalog.rows
            val siteByName = rows.filter { it.kind == KnowledgeIndex.SITE }.associateBy { it.name }
            return rows.filter { it.kind in KNOWLEDGE_KINDS }.map { e ->
                val isApp = e.kind == KnowledgeIndex.APP
                val info = GuideCatalog.info(e)
                val links = e.links.mapNotNull { raw ->
                    val parts = raw.split('|').map { it.trim() }
                    if (parts.size in 2..3) Link(parts[0], parts[1], parts.getOrNull(2)) else null
                }
                val webDomains = if (isApp) {
                    e.sites.flatMap { s -> siteByName[s]?.domains.orEmpty() }.distinct()
                } else {
                    emptyList()
                }
                KnowledgeEntry(
                    name = e.name,
                    display = e.display,
                    surface = if (isApp) Surface.Android else Surface.Web,
                    packages = e.packages,
                    domains = e.domains,
                    aliases = e.aliases,
                    open = e.open,
                    description = e.description,
                    body = catalog.fullText(info)?.trim()?.ifEmpty { null },
                    packageAliases = e.packageAliases,
                    links = links,
                    related = if (isApp) e.sites else e.apps,
                    webDomains = webDomains,
                    commands = e.commands,
                )
            }
        }
    }
}
