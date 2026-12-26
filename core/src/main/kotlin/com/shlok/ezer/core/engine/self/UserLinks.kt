package com.shlok.ezer.core.engine.self

import com.shlok.ezer.core.engine.tool.WebAddress
import java.util.Locale

/** Links that Ezer may open in the browser of the user. */
object UserLinks {
    const val LONGEST = 2048

    private val SCHEME = Regex("^([A-Za-z][A-Za-z0-9+.-]*):")
    private val PORT = Regex("^[^:]+:\\d+(?:[/?#].*)?$")
    private val WEB = setOf("http", "https")

    /** Null when the link may be opened, else what is wrong with it. */
    fun check(url: String): String? {
        val link = url.trim()
        if (link.isEmpty()) return "the URL is empty"
        if (link.length > LONGEST) return "the URL is longer than $LONGEST characters"
        if (link.any { it.isWhitespace() || it.isISOControl() }) return "the URL must not contain spaces or control characters"
        val scheme = SCHEME.find(link)?.groupValues?.get(1)?.lowercase(Locale.ROOT) ?: return "the URL must start with http:// or https://"
        if (scheme !in WEB) return "only http/https URLs can be opened, not $scheme:"
        val place = WebAddress.of(link)
        return when {
            place?.named == true -> "URLs with a username or password are not allowed"
            place == null || place.host.isEmpty() -> "the URL has no domain"
            else -> null
        }
    }

    /** The site of a web link, the way sites are named everywhere in Ezer: small letters, without `www.`. */
    fun host(url: String): String? = WebAddress.of(url.trim())?.takeUnless { it.named }?.let { plain(it.host) }

    /** The same for what a person or a model writes: a link or only the site. */
    fun hostOf(text: String): String? {
        val given = text.trim()
        if (WebAddress.of(given) != null) return host(given)
        if (SCHEME.containsMatchIn(given) && !PORT.matches(given)) return null
        return WebAddress.place(given).takeUnless { it.named }?.let { plain(it.host) }
    }

    private fun plain(host: String): String? = host.trimEnd('.').removePrefix("www.").ifEmpty { null }
}
