package com.shlok.ezer.core.engine.tool

import java.util.Locale

/** The parts of an http(s) link that say where it leads, read the way a browser reads them. */
internal class WebAddress private constructor(val host: String, val port: String?, val named: Boolean) {
    companion object {
        private val START = Regex("^(?:[Hh][Tt][Tt][Pp][Ss]?)://")

        /** Null when [url] is no web link. The host is empty when it names none. A browser takes a backslash for a slash. */
        fun of(url: String): WebAddress? = START.find(url)?.let { place(url.substring(it.range.last + 1)) }

        /** The same for the part after `://`. */
        fun place(rest: String): WebAddress {
            val all = rest.substringBefore('/').substringBefore('\\').substringBefore('?').substringBefore('#')
            val named = '@' in all
            val place = all.substringAfterLast('@')
            val host = if (place.startsWith("[")) place.substringBefore(']') + "]" else place.substringBefore(':')
            val port = place.removePrefix(host).takeIf { it.startsWith(":") }?.drop(1)
            return WebAddress(host.lowercase(Locale.ROOT), port, named)
        }
    }
}
