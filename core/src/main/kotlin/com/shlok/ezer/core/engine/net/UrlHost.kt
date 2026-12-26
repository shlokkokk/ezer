package com.shlok.ezer.core.engine.net

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.IDN

/** Hosts of web addresses, and which of them belong together. When unsure, two hosts are different sites. */
object UrlHost {
    /** The host without one leading `www.`. */
    fun of(url: String): String? = raw(url)?.removePrefix("www.")?.takeIf { it.isNotEmpty() }

    /** The host as a browser reads it, in lower-case ASCII and without final dots, IPv6 in brackets. Needs a scheme. */
    internal fun raw(url: String): String? {
        val text = url.trim()
        val scheme = SCHEME.find(text)?.groupValues?.get(1) ?: return null
        val web = scheme.equals("http", true) || scheme.equals("https", true)
        // OkHttp reads only web addresses. The part with the host looks the same in all the others.
        val readable = if (web) text else "http" + text.drop(scheme.length)
        val host = readable.toHttpUrlOrNull()?.host?.trimEnd('.').orEmpty()
        return if (':' in host) "[$host]" else host.ifEmpty { null }
    }

    /** An http(s) address as a browser reads it. */
    internal fun address(url: String): HttpUrl? = url.trim().toHttpUrlOrNull()

    fun sameSite(a: String, b: String): Boolean {
        val first = of(a) ?: return false
        val second = of(b) ?: return false
        if (first == second) return true
        return registrable(first)?.let { it == registrable(second) } == true
    }

    /** The site a host belongs to: the name its owner registered, with the suffix. */
    fun registrable(host: String): String? {
        val typed = host.trim().trimEnd('.').lowercase()
        val name = if (typed.all { it.code < 128 }) typed else runCatching { IDN.toASCII(typed) }.getOrNull() ?: return null
        val labels = name.split('.')
        if (':' in name || IpText.looksNumeric(name) || labels.size < 2 || labels.any { it.isEmpty() }) return null
        // Every storage bucket and server there has its own owner, at many different depths.
        if (name.endsWith(".amazonaws.com")) return name
        val suffix = if (twoPartSuffix(labels)) 2 else 1
        if (labels.size <= suffix) return null
        val byRule = labels.takeLast(suffix + 1).joinToString(".")
        val listed = publicList(name) ?: return byRule
        return listed.site?.let { if (it.length > byRule.length) it else byRule }
    }

    private fun twoPartSuffix(labels: List<String>): Boolean {
        val (second, last) = labels.takeLast(2)
        return "$second.$last" in SUFFIXES || (last.length == 2 && (second.length <= 3 || second in COUNTRY_PARTS))
    }

    private class Listed(val site: String?)

    /** The public suffix list inside OkHttp. Null when it cannot be read. */
    private fun publicList(name: String): Listed? = runCatching {
        Listed(HttpUrl.Builder().scheme("http").host(name).build().topPrivateDomain())
    }.getOrNull()

    private val SCHEME = Regex("^([A-Za-z][A-Za-z0-9+.-]*)://(?=[^/\\\\?#])")
    private val COUNTRY_PARTS = setOf("co", "com", "net", "org", "gov", "edu", "ac", "or", "ne", "go")
    private val SUFFIXES = setOf(
        "com.cn", "net.cn", "org.cn", "gov.cn", "edu.cn", "ac.cn", "com.hk", "com.tw", "com.mo", "com.sg", "com.au", "com.br",
        "co.uk", "org.uk", "ac.uk", "co.jp", "ne.jp", "or.jp", "co.kr", "co.in", "co.nz",
        "github.io", "vercel.app", "pages.dev", "netlify.app", "blogspot.com", "herokuapp.com", "amazonaws.com", "workers.dev",
        "web.app", "appspot.com", "firebaseapp.com",
    )
}
