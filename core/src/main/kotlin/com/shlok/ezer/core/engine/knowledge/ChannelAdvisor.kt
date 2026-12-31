package com.shlok.ezer.core.engine.knowledge

import com.shlok.ezer.core.engine.net.UrlHost

data class ChannelFacts(
    val installed: Set<String>,
    val loggedInSites: Set<String>,
    val webAvailable: Boolean,
    val challengedSites: Set<String> = emptySet(),
)

object ChannelAdvisor {
    private const val HEADER = "Available channels: "
    private const val MAX_CHANNELS = 3

    fun line(entries: List<KnowledgeEntry>, skills: GuideCatalog?, facts: ChannelFacts): String? =
        entries.groupBy { it.service }.mapNotNull { (service, same) -> channel(service, same, skills, facts) }.take(MAX_CHANNELS)
            .ifEmpty { null }?.joinToString(" | ", HEADER)

    /** Null when the service has neither an app nor a site that can be used now. */
    private fun channel(service: String, same: List<KnowledgeEntry>, skills: GuideCatalog?, facts: ChannelFacts): String? {
        val ways = listOfNotNull(app(service, same, skills, facts), if (facts.webAvailable) web(service, same, skills, facts) else null)
        return if (ways.isEmpty()) null else "${same.first().display}: ${ways.joinToString("; ")}"
    }

    private fun app(service: String, same: List<KnowledgeEntry>, skills: GuideCatalog?, facts: ChannelFacts): String? {
        val packages = same.flatMap { it.packages }.ifEmpty { return null }
        val state = packages.firstOrNull { it in facts.installed }?.let { "app: installed ($it)" } ?: "app: not installed"
        return if (skills?.hasRoute(service, "android") == true) "$state, known way to do it in the app" else state
    }

    private fun web(service: String, same: List<KnowledgeEntry>, skills: GuideCatalog?, facts: ChannelFacts): String? {
        val domains = same.flatMap { it.domains + if (it.surface == Surface.Android) it.related else emptyList() }
            .map { it.trim().lowercase().removePrefix("www.") }.filter { it.isNotEmpty() }.distinct().ifEmpty { return null }
        fun Set<String>.ofThisSite() = firstOrNull { host -> domains.any { UrlHost.sameSite("https://$it", "https://$host") } }
        return listOfNotNull(
            "web: ${domains.first()}",
            "known way to do it on the web".takeIf { skills?.hasRoute(service, "browser") == true },
            facts.loggedInSites.ofThisSite()?.let { "signed in within Ezer ($it)" },
            facts.challengedSites.ofThisSite()?.let { "recently hit a verification or block here ($it); the user can clear this site's data in settings" },
        ).joinToString(", ")
    }
}
