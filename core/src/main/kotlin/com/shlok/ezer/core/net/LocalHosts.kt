package com.shlok.ezer.core.net

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.Inet6Address
import java.net.InetAddress

object LocalHosts {
    /**
     * A local host may be used without encryption, so this only accepts what every resolver reads as local.
     * To keep somebody away from local addresses use [reachesLocal].
     */
    fun isLocal(host: String): Boolean {
        val h = normalize(host)
        if (h.isEmpty()) return false
        if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local")) return true
        ipv4(h)?.let { (a, b) -> return privateIpv4(a, b) }
        if (':' in h) {
            if (h == "::1" || h == "0:0:0:0:0:0:0:1") return true
            if (h.startsWith("::ffff:")) {
                val (a, b) = ipv4(h.removePrefix("::ffff:")) ?: return false
                return privateIpv4(a, b)
            }
            val first = h.substringBefore(':').toIntOrNull(16) ?: return false
            return first and 0xfe00 == 0xfc00 || first and 0xffc0 == 0xfe80
        }
        return false
    }

    private fun privateIpv4(a: Int, b: Int) =
        a == 127 || a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254)

    
    fun isPrivateOrMesh(host: String): Boolean {
        if (isLocal(host)) return true
        val h = normalize(host)
        if (h.isEmpty()) return false
        ipv4(h)?.let { (a, b) -> return a == 100 && b in 64..127 }
        if (h.startsWith("::ffff:")) {
            val (a, b) = ipv4(h.removePrefix("::ffff:")) ?: return false
            return a == 100 && b in 64..127
        }
        return false
    }

    
    fun bypassesProxy(host: String): Boolean {
        if (isLocal(host)) return true
        val h = normalize(host)
        if (h.isEmpty()) return false
        if (PROXY_SUFFIXES.any { h.endsWith(it) }) return true
        ipv4(h)?.let { (a, b) -> return a == 100 && b in 64..127 }
        if (':' in h) return false
        return '.' !in h
    }

    
    fun unencryptedRemote(url: String): Boolean {
        val u = url.trim().toHttpUrlOrNull() ?: return false
        return !u.isHttps && !isLocal(u.host)
    }

    /** True if [host] may lead to this phone or the local network, however it is written. For blocking, never to allow more. */
    fun reachesLocal(host: String): Boolean {
        if (bypassesProxy(host)) return true
        val h = normalize(host).substringBefore('%')
        if (h.endsWith(".localdomain")) return true
        if (':' in h) return runCatching { InetAddress.getByName("[$h]") }.getOrNull()?.let(::isLocalAddress) == true
        return looseIpv4(h, octal = true)?.let(::localIpv4) == true || looseIpv4(h, octal = false)?.let(::localIpv4) == true
    }

    fun isLocalAddress(address: InetAddress): Boolean {
        val b = address.address.map { it.toInt() and 0xff }
        if (address !is Inet6Address) return localIpv4(b)
        val zeros = b.indexOfFirst { it != 0 }
        return when {
            address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress || address.isSiteLocalAddress -> true
            b[0] and 0xfe == 0xfc -> true
            // IPv4 inside IPv6: compatible, mapped, NAT64 and 6to4
            zeros >= 12 || (zeros == 10 && b[10] == 0xff && b[11] == 0xff) -> localIpv4(b.takeLast(4))
            b.take(12) == NAT64 -> localIpv4(b.takeLast(4))
            b[0] == 0x20 && b[1] == 0x02 -> localIpv4(b.subList(2, 6))
            else -> false
        }
    }

    private fun localIpv4(b: List<Int>) = b[0] == 0 || privateIpv4(b[0], b[1]) || (b[0] == 100 && b[1] in 64..127)

    /** One to four numbers, the last one fills the rest: `127.1`, `0x7f.1`, `2130706433`. A leading zero is octal for some resolvers only. */
    private fun looseIpv4(h: String, octal: Boolean): List<Int>? {
        val parts = h.split('.')
        if (parts.size > 4) return null
        val n = parts.map { p ->
            when {
                p.isEmpty() || !p[0].isDigit() -> null
                p.startsWith("0x") -> if (p.length == 2) 0L else p.drop(2).toLongOrNull(16)
                octal && p.length > 1 && p[0] == '0' -> p.toLongOrNull(8)
                else -> p.toLongOrNull()
            }?.takeIf { it >= 0 } ?: return null
        }
        val rest = 5 - n.size
        if (n.dropLast(1).any { it > 255 } || n.last() >= 1L shl (8 * rest)) return null
        return n.dropLast(1).map { it.toInt() } + (rest - 1 downTo 0).map { (n.last() shr (8 * it) and 0xff).toInt() }
    }

    private val NAT64 = listOf(0, 0x64, 0xff, 0x9b) + List(8) { 0 }

    private val PROXY_SUFFIXES = listOf(".lan", ".home.arpa", ".internal")

    
    val BYPASS_RULES: List<String> = listOf(
        "localhost", "*.localhost", "*.local", "*.lan", "*.home.arpa", "*.internal",
        "127.0.0.0/8", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16", "100.64.0.0/10",
        "fc00::/7", "fe80::/10",
    )

    
    const val NO_PROXY = "localhost,127.0.0.1,::1,127.0.0.0/8,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,169.254.0.0/16,100.64.0.0/10," +
        "fc00::/7,fe80::/10,.localhost,.local,.lan,.home.arpa,.internal"

    private fun normalize(host: String) = host.trim().trimStart('[').trimEnd(']').trimEnd('.').lowercase()

    
    private fun ipv4(h: String): Pair<Int, Int>? {
        val parts = h.split('.')
        if (parts.size != 4) return null
        val n = parts.map { p -> p.toIntOrNull()?.takeIf { p.isNotEmpty() && p.all(Char::isDigit) && it in 0..255 } ?: return null }
        return n[0] to n[1]
    }
}
