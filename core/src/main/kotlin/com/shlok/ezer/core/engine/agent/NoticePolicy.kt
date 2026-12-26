package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.tool.Verb

sealed interface KnowledgeLookup {
    data class App(val pkg: String) : KnowledgeLookup
    data class Site(val host: String) : KnowledgeLookup
}

object NoticePolicy {
    fun imageNote(kind: String): String = when (kind) {
        "recalled" -> "Recalled image from earlier in this run."
        "file" -> "Attached file image."
        "screenshot" -> "Current screen capture."
        else -> "Screen frame after the last action."
    }

    fun knowledgeAfter(verb: Verb?, place: String?, ok: Boolean): KnowledgeLookup? {
        if (verb == null || place.isNullOrBlank()) return null
        val isAppVerb = verb == Verb.Observe || verb == Verb.ListElements || verb == Verb.LaunchApp
        val isSiteVerb = verb == Verb.Observe || verb == Verb.ListElements || verb == Verb.Navigate || verb == Verb.ReadPage

        if (ok && isSiteVerb && ('.' in place && !place.contains(' ') && (place.startsWith("http") || '/' in place || place.startsWith("www.")))) {
            val host = extractHost(place)
            if (!host.isNullOrBlank()) return KnowledgeLookup.Site(host)
        }
        if (isAppVerb && !place.startsWith("http") && !place.contains('/')) {
            return KnowledgeLookup.App(place.trim())
        }
        return null
    }

    private fun extractHost(raw: String): String? {
        val withoutScheme = raw.substringAfter("://", raw)
        val authority = withoutScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val host = authority.substringBefore(':').trim().lowercase()
        if (host.isEmpty()) return null
        return host.removePrefix("www.")
    }
}
