package com.shlok.ezer.core.engine.knowledge

object SiteMatch {
    fun score(host: String, domains: List<String>): Int? {
        val h = host.lowercase().removePrefix("www.")
        return domains.asSequence()
            .map { it.lowercase() }
            .filter { d -> h == d || h.endsWith(".$d") }
            .map { it.length }
            .maxOrNull()
    }

    fun <T> best(host: String, items: List<T>, domains: (T) -> List<String>): List<T> {
        val scored = items.mapNotNull { item ->
            val s = score(host, domains(item)) ?: return@mapNotNull null
            item to s
        }
        val top = scored.maxOfOrNull { it.second } ?: return emptyList()
        return scored.filter { it.second == top }.map { it.first }
    }
}
