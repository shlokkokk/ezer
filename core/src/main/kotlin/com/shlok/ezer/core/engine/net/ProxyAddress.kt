package com.shlok.ezer.core.engine.net

import java.io.ByteArrayOutputStream
import java.net.IDN
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI

/** One proxy as the user typed it. */
class ProxyAddress private constructor(
    val scheme: String,
    val host: String,
    val port: Int,
    val user: String,
    val password: String,
) {
    val socks: Boolean get() = scheme == "socks5" || scheme == "socks5h"
    val hasCredentials: Boolean get() = user.isNotEmpty() || password.isNotEmpty()

    /** False for `https`: only commands in the runtime can use such a proxy. */
    val forApp: Boolean get() = scheme != "https"

    private val hostText get() = if (':' in host) "[$host]" else host

    /** Safe to show: never holds the login. */
    val display: String get() = "$scheme://$hostText:$port"

    /** The address with its login, in the strict spelling every version of the app can read. For the encrypted store only. */
    fun savedText(): String {
        val login = if (hasCredentials) "${encoded(user)}:${encoded(password)}@" else ""
        return "$scheme://$login$hostText:$port"
    }

    /** The name of the proxy is looked up when connecting, not here. */
    fun javaProxy(): Proxy =
        Proxy(if (socks) Proxy.Type.SOCKS else Proxy.Type.HTTP, InetSocketAddress.createUnresolved(host, port))

    internal fun isAt(host: String?, port: Int): Boolean =
        host != null && port == this.port && LocalHosts.normal(host) == LocalHosts.normal(this.host)

    override fun toString(): String = display

    companion object {
        val SCHEMES: Set<String> = setOf("http", "https", "socks5", "socks5h")

        fun parse(text: String): ProxyAddress? {
            val typed = text.trim()
            if (typed.any { it.isWhitespace() || it.isISOControl() }) return null
            val scheme = typed.substringBefore("://", "").lowercase().takeIf { it in SCHEMES } ?: return null
            val rest = typed.substringAfter("://")
            val authority = rest.takeWhile { it !in "/?#\\" }
            if (rest.removePrefix(authority).let { it.isNotEmpty() && it != "/" }) return null
            val login = authority.substringBeforeLast('@', "")
            val place = authority.substringAfterLast('@')
            val port = place.substringAfterLast(':', "").takeIf { p -> p.isNotEmpty() && p.all { it in '0'..'9' } }
                ?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val host = validHost(place.substringBeforeLast(':')) ?: return null
            return ProxyAddress(
                scheme, host, port,
                decoded(login.substringBefore(':')) ?: return null,
                decoded(login.substringAfter(':', "")) ?: return null,
            )
        }

        /** Empty text is valid too, it means no proxy. */
        fun valid(text: String): Boolean = text.isBlank() || parse(text) != null

        private fun validHost(text: String): String? {
            val ascii = if (text.all { it.code < 128 }) text else runCatching { IDN.toASCII(text) }.getOrNull() ?: return null
            // The strict Java rules decide, because the version before this one read the saved text with them.
            val host = runCatching { URI("http://$ascii:1").parseServerAuthority().host }.getOrNull() ?: return null
            return host.removePrefix("[").removeSuffix("]").takeIf { it.isNotEmpty() }
        }

        private fun decoded(text: String): String? {
            if ('%' !in text) return text
            val out = ByteArrayOutputStream()
            var i = 0
            while (i < text.length) {
                if (text[i] == '%') {
                    val hex = text.substring(i + 1, minOf(i + 3, text.length))
                    if (hex.length != 2 || hex.any { it !in HEX }) return null
                    out.write(hex.toInt(16))
                    i += 3
                } else {
                    val end = text.indexOf('%', i).let { if (it < 0) text.length else it }
                    out.write(text.substring(i, end).toByteArray())
                    i = end
                }
            }
            return String(out.toByteArray(), Charsets.UTF_8)
        }

        private fun encoded(text: String): String = buildString {
            for (b in text.toByteArray()) {
                val c = (b.toInt() and 0xFF).toChar()
                if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "-._~") append(c)
                else append('%').append("%02X".format(c.code))
            }
        }

        private const val HEX = "0123456789abcdefABCDEF"
    }
}
