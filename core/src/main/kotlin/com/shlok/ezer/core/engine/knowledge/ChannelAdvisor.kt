package com.shlok.ezer.core.engine.knowledge

import com.shlok.ezer.core.net.UrlHost

data class ChannelFacts(
    val installed: Set<String>,
    val loggedInSites: Set<String>,
    val webAvailable: Boolean,
    val challengedSites: Set<String> = emptySet(),
)

object ChannelAdvisor {
    private const val HEADER = "Available channels: "
    private const val MAX_CHANNELS = 3

    fun line(
        entries: List<KnowledgeEntry>,
        skills: GuideCatalog?,
        facts: ChannelFacts,
    ): String? {
        if (entries.isEmpty()) return null
        val grouped = entries.groupBy { it.service }
        val lines = grouped.entries.take(MAX_CHANNELS).map { (service, same) ->
            val packages = same.flatMap { it.packages }.distinct()
            val installedPkg = packages.firstOrNull { it in facts.installed }
            val app = buildString {
                if (installedPkg != null) {
                    append("app: installed (")
                    append(installedPkg)
                    append(')')
                } else {
                    append("app: not installed")
                }
                if (skills?.hasRoute(service, "android") == true) {
                    append(", known way to do it in the app")
                }
            }
            val domains = (same.flatMap { it.domains } + same.flatMap { it.webDomains }).distinct()
            val web = if (facts.webAvailable && domains.isNotEmpty()) {
                val d = domains.first()
                val notes = ArrayList<String>()
                if (skills?.hasRoute(service, "browser") == true) {
                    notes.add("known way to do it on the web")
                }
                val signedIn = facts.loggedInSites.firstOrNull { site ->
                    domains.any { UrlHost.sameSite(asUrl(site), asUrl(it)) }
                }
                if (signedIn != null) {
                    notes.add("signed in within Ezer ($signedIn)")
                }
                val challenged = facts.challengedSites.firstOrNull { site ->
                    domains.any { UrlHost.sameSite(asUrl(site), asUrl(it)) }
                }
                if (challenged != null) {
                    notes.add("recently hit a verification or block here ($challenged); the user can clear this site's data in settings")
                }
                (listOf("web: $d") + notes).joinToString(", ")
            } else {
                null
            }
            // Use a colon separator instead of an em dash.
            "${same.first().display}: " + listOfNotNull(app, web).joinToString("; ")
        }
        return HEADER + lines.joinToString(" | ")
    }

    private fun asUrl(hostOrUrl: String): String =
        if ("://" in hostOrUrl) hostOrUrl else "https://$hostOrUrl"
}
