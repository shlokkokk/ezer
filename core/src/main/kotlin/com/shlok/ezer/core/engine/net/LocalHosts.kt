package com.shlok.ezer.core.engine.net

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.InetAddress

/** Which hosts belong to this phone or its own network. Decides from the text alone, without a name server. */
object LocalHosts {
    /** This phone or its LAN for sure. Plain http with secrets is allowed there, so an unusual spelling is not enough. */
    fun isLocal(host: String): Boolean {
        val name = normal(host)
        return name == "localhost" || LOCAL_NAMES.any { name.endsWith(it) } || usualIp(name)?.let(::onOwnNetwork) == true
    }

    /** [isLocal], and the addresses that mesh VPNs hand out. */
    fun isPrivateOrMesh(host: String): Boolean =
        isLocal(host) || usualIp(normal(host))?.let(::isMesh) == true

    /** Never sent to the proxy: it could not reach these, or would reach its own network instead. */
    fun bypassesProxy(host: String): Boolean {
        val name = normal(host)
        val ips = readings(name)
        return isPrivateOrMesh(name) || isLanName(name) ||
            (ips.isNotEmpty() && ips.all { onOwnNetwork(it) || isMesh(it) || isAny(it) })
    }

    /** For blocking only: also every unusual spelling that some resolver takes for this phone or its network. */
    internal fun reachesLocal(host: String): Boolean {
        val name = normal(host)
        return LOCAL_NAMES.any { name.endsWith(it) } || isLanName(name) || readings(name).any { !isPublic(it) }
    }

    private fun isLanName(name: String): Boolean =
        LAN_NAMES.any { name.endsWith(it) } || (name.isNotEmpty() && '.' !in name && ':' !in name && !IpText.looksNumeric(name))

    /** The IP in the spelling everybody reads the same way. */
    private fun usualIp(name: String): ByteArray? {
        val ip = IpText.parse(name) ?: return null
        val unusual = ':' in name && ((ip.size == 4 && '.' !in name) || (isLoopback(ip) && name !in LOOPBACK_V6))
        return ip.takeIf { !unusual && !isAny(it) }
    }

    /** What a number can mean. `010.0.0.1` is 8.0.0.1 for one resolver and 10.0.0.1 for another. */
    private fun readings(name: String): List<ByteArray> {
        IpText.parse(name)?.let { return listOf(it) }
        val decimal = name.split('.').takeIf { it.size == 4 }?.joinToString(".") { it.trimStart('0').ifEmpty { "0" } }
        return listOfNotNull(IpText.parseLoose(name), decimal?.let(IpText::parse))
    }

    /** For an address a name server gave. */
    internal fun isPublic(address: InetAddress): Boolean = isPublic(IpText.unmapped(address.address))

    /**
     * What VPN apps on phones answer for every name, instead of the real address. The IPv4 ones count as public anyway. These look like a
     * local network and lead to the internet.
     */
    internal fun isStandIn(address: InetAddress): Boolean = isStandIn(IpText.unmapped(address.address))
    internal fun isStandIn(host: String): Boolean = IpText.parse(normal(host))?.let(::isStandIn) == true
    private fun isStandIn(ip: ByteArray): Boolean = ip.size == 16 && STAND_INS.any { ip.startsWith(it) }

    /** A valid plain http address of a host that is not local. */
    fun unencryptedRemote(url: String): Boolean {
        val address = url.trim().toHttpUrlOrNull() ?: return false
        return !address.isHttps && !isLocal(address.host)
    }

    internal fun normal(host: String): String =
        host.trim().removePrefix("[").removeSuffix("]").trimEnd('.').lowercase()

    private fun onOwnNetwork(ip: ByteArray): Boolean {
        val a = ip[0].toInt() and 0xFF
        val b = ip[1].toInt() and 0xFF
        if (ip.size == 4) {
            return a == 127 || a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254)
        }
        return isLoopback(ip) || (a and 0xFE) == 0xFC || (a == 0xFE && (b and 0xC0) == 0x80)
    }

    private fun isLoopback(ip: ByteArray) = ip.size == 16 && (0..14).all { ip[it] == ZERO } && ip[15].toInt() == 1

    /** `0.0.0.0` and `::` lead to this phone itself. */
    private fun isAny(ip: ByteArray) = ip.all { it == ZERO }

    private fun isMesh(ip: ByteArray): Boolean =
        ip.size == 4 && ip[0].toInt() == 100 && (ip[1].toInt() and 0xC0) == 64

    /** 198.18.0.0/15 counts as public: VPN apps on phones answer every name with an address from there. */
    private fun isPublic(ip: ByteArray): Boolean {
        if (onOwnNetwork(ip) || isMesh(ip) || isAny(ip)) return false
        val a = ip[0].toInt() and 0xFF
        if (ip.size == 4) return a != 0 && a < 224
        if (a == 0xFF || (a == 0xFE && (ip[1].toInt() and 0xC0) == 0xC0)) return false
        return embeddedV4(ip)?.let(::isPublic) ?: true
    }

    /** IPv4 inside NAT64, 6to4 and the old compatible form. */
    private fun embeddedV4(ip: ByteArray): ByteArray? = when {
        ip.startsWith(NAT64) || (0..11).all { ip[it] == ZERO } -> ip.copyOfRange(12, 16)
        ip[0].toInt() == 0x20 && ip[1].toInt() == 0x02 -> ip.copyOfRange(2, 6)
        else -> null
    }

    private fun ByteArray.startsWith(start: ByteArray) = start.indices.all { this[it] == start[it] }

    private const val ZERO: Byte = 0
    private val NAT64 = byteArrayOf(0, 0x64, 0xFF.toByte(), 0x9B.toByte(), 0, 0, 0, 0, 0, 0, 0, 0)
    private val STAND_INS = listOf(byteArrayOf(0xFC.toByte(), 0), byteArrayOf(0xFD.toByte(), 0xFE.toByte(), 0xDC.toByte(), 0xBA.toByte(), 0x98.toByte(), 0x76, 0, 0))
    private val LOCAL_NAMES = listOf(".localhost", ".local")
    private val LAN_NAMES = listOf(".lan", ".home.arpa", ".internal", ".localdomain")
    private val LOOPBACK_V6 = setOf("::1", "0:0:0:0:0:0:0:1")

    /** For a WebView. It adds its own loopback addresses to them. */
    val BYPASS_RULES: List<String> = listOf(
        "localhost", "*.localhost", "*.local", "*.lan", "*.home.arpa", "*.internal",
        "127.0.0.0/8", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16", "100.64.0.0/10", "fc00::/7", "fe80::/10",
    )

    /** For command line programs. */
    const val NO_PROXY: String = "localhost,127.0.0.1,::1,127.0.0.0/8,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,169.254.0.0/16," +
        "100.64.0.0/10,fc00::/7,fe80::/10,.localhost,.local,.lan,.home.arpa,.internal"
}
