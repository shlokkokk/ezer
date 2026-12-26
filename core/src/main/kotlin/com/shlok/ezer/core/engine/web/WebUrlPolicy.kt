package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.engine.net.UrlHost
import java.net.URLDecoder

/** A link that belongs to an app. [packageName] is only set when the link itself says which one. */
data class ExternalLink(val url: String, val packageName: String?)

/** What the browser may open, what belongs to an app instead, and which addresses are the same site. */
object WebUrlPolicy {
    /** Null when the browser may open [url], otherwise why not. */
    fun checkNavigable(url: String): String? {
        val text = url.trim()
        val scheme = scheme(text)
        return when {
            text.isEmpty() -> "the URL is empty"
            external(text) != null -> "this is a link that opens an app, so it is not opened in the browser; when the task needs that app, open it on the phone"
            scheme == null -> "the URL must start with http:// or https://"
            scheme !in WEB -> "only http/https URLs can be opened, not $scheme:"
            UrlHost.raw(text) == null -> "the URL has no domain"
            else -> null
        }
    }

    fun external(url: String): ExternalLink? {
        val text = url.trim()
        val scheme = scheme(text) ?: return null
        return when (scheme) {
            "intent" -> ExternalLink(text, intentPart(text, "package=")?.let(::packageOrNull))
            "market" -> ExternalLink(text, param(text, "id")?.let(::packageOrNull))
            in WEB -> if (isStorePage(text)) ExternalLink(text, param(text, "id")?.let(::packageOrNull)) else null
            in BROWSER_ONLY -> null
            else -> ExternalLink(text, null)
        }
    }

    /** The web page an app link names for phones without the app. */
    fun fallbackUrl(link: ExternalLink): String? = intentPart(link.url, "S.browser_fallback_url=")
        ?.takeIf { scheme(link.url) == "intent" }?.let(::decoded)?.takeIf { checkNavigable(it) == null }

    fun host(url: String): String? = UrlHost.of(withScheme(url))

    /** `//a.com` is how pages write an address with the scheme of the page. */
    private fun withScheme(url: String) = url.trim().let { if (it.startsWith("//")) "https:$it" else it }

    fun sameSite(a: String, b: String): Boolean = UrlHost.sameSite(withScheme(a), withScheme(b))

    fun registrable(host: String): String? = UrlHost.registrable(host)

    fun sameOrigin(a: String, b: String): Boolean = origin(a)?.let { it == origin(b) } == true

    private fun origin(url: String): Triple<String, String, Int>? {
        val scheme = scheme(url.trim())?.takeIf { it in WEB } ?: return null
        val parsed = UrlHost.address(url) ?: return null
        return Triple(scheme, UrlHost.raw(url) ?: return null, parsed.port)
    }

    /** The scheme in lower case. `localhost:3000` has none: what follows is a port. */
    private fun scheme(url: String): String? {
        val name = url.substringBefore(':', "").takeIf(SCHEME::matches)?.lowercase() ?: return null
        val after = url.substring(name.length + 1)
        return name.takeUnless { it !in NUMBERS && PORT.containsMatchIn(after) }
    }

    private fun isStorePage(url: String): Boolean {
        val address = UrlHost.address(url) ?: return false
        return STORES.any { (host, path) -> address.host.trimEnd('.') == host && address.encodedPath.startsWith(path) }
    }

    /** A field of the last part of an `intent:` link. */
    private fun intentPart(url: String, field: String): String? =
        url.substringAfter("#Intent;", "").split(';').firstOrNull { it.startsWith(field) }?.drop(field.length)

    private fun param(url: String, name: String): String? = url.substringBefore('#').substringAfter('?', "").split('&')
        .firstOrNull { it.substringBefore('=') == name && '=' in it }?.let { decoded(it.substringAfter('=')) }

    private fun decoded(text: String): String? = runCatching { URLDecoder.decode(text, "UTF-8") }.getOrNull()

    private fun packageOrNull(name: String): String? = name.takeIf(PACKAGE::matches)

    private val SCHEME = Regex("[A-Za-z][A-Za-z0-9+.-]*")
    private val PORT = Regex("^[0-9]+(?:[/?#]|$)")
    private val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+")
    private val WEB = setOf("http", "https")

    /** Known to browsers only: no app is asked for these. */
    private val BROWSER_ONLY = setOf("file", "content", "javascript", "data", "about", "blob")

    /** After these a number is the point of the link and no port. */
    private val NUMBERS = setOf("tel", "sms", "smsto", "mms", "mmsto", "callto", "fax", "wtai")
    private val STORES = listOf("play.google.com" to "/store/apps", "market.android.com" to "/details", "apps.apple.com" to "/", "itunes.apple.com" to "/")
}
