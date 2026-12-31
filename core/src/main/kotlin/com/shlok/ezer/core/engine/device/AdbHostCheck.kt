package com.shlok.ezer.core.engine.device

import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Collections

/**
 * Answers one question: is this host the phone itself? Only `localhost` and written out addresses are understood. Java's
 * own parser is not used, because it asks a name server for everything it does not know.
 */
object AdbHostCheck {
    /** One address of this phone and the network interface that has it. */
    class OwnAddress(val bytes: ByteArray, val zone: String, val zoneIndex: Int)

    private class Literal(val bytes: ByteArray, val zone: String?)

    fun isOwnAddress(host: String, own: () -> List<OwnAddress> = ::phoneAddresses): Boolean = resolve(host, own) != null

    /** The address to connect to, or null when [host] is not this phone. */
    fun resolve(host: String, own: () -> List<OwnAddress> = ::phoneAddresses): InetAddress? {
        val wanted = parse(host) ?: return null
        val address = InetAddress.getByAddress(wanted.bytes)
        val mine = own()
        if (address.isLoopbackAddress && (wanted.zone == null || mine.any { inZone(wanted.zone, it) })) return address
        val found = mine.firstOrNull { it.bytes.contentEquals(wanted.bytes) && inZone(wanted.zone, it) } ?: return null
        return if (address is Inet6Address && address.isLinkLocalAddress) Inet6Address.getByAddress(null, wanted.bytes, found.zoneIndex)
        else address
    }

    private fun inZone(zone: String?, address: OwnAddress) =
        zone == null || zone == address.zone || zone == address.zoneIndex.toString()

    private fun parse(text: String): Literal? {
        val host = text.trim()
        if (host.removeSuffix(".").equals("localhost", ignoreCase = true)) return Literal(byteArrayOf(127, 0, 0, 1), null)
        val bare = if (host.startsWith('[') && host.endsWith(']')) host.drop(1).dropLast(1).also { if (':' !in it) return null } else host
        if (':' !in bare) return ipv4(bare)?.let { Literal(it, null) }
        val zone = bare.substringAfter('%', "").takeIf { '%' in bare }
        if (zone != null && zone.isEmpty()) return null
        return ipv6(bare.substringBefore('%'))?.let { Literal(unmapped(it), zone) }
    }

    /** Four decimal numbers. Short, octal and hexadecimal forms mean different hosts to different programs, so none is accepted. */
    private fun ipv4(text: String): ByteArray? {
        val parts = text.split('.')
        if (parts.size != 4) return null
        return ByteArray(4) { i ->
            val part = parts[i]
            if (part.isEmpty() || part.length > 3 || part.any { it !in '0'..'9' } || part.length > 1 && part[0] == '0') return null
            part.toInt().also { if (it > 255) return null }.toByte()
        }
    }

    private fun ipv6(text: String): ByteArray? {
        val gap = text.indexOf("::")
        if (gap < 0) return groups(text)?.takeIf { it.size == 16 }
        if (text.indexOf("::", gap + 1) >= 0) return null
        val head = groups(text.substring(0, gap)) ?: return null
        val tail = groups(text.substring(gap + 2)) ?: return null
        val zeros = 16 - head.size - tail.size
        return if (zeros < 2) null else head + ByteArray(zeros) + tail
    }

    private fun groups(text: String): ByteArray? {
        if (text.isEmpty()) return ByteArray(0)
        val parts = text.split(':')
        var bytes = ByteArray(0)
        for ((i, part) in parts.withIndex()) {
            bytes += when {
                '.' in part && i == parts.lastIndex -> ipv4(part) ?: return null
                part.length !in 1..4 || part.any { it.digitToIntOrNull(16) == null || it.code > 127 } -> return null
                else -> part.toInt(16).let { byteArrayOf((it shr 8).toByte(), it.toByte()) }
            }
        }
        return bytes
    }

    /** `::ffff:a.b.c.d` is the IPv4 address in it. */
    private fun unmapped(bytes: ByteArray): ByteArray {
        val mapped = bytes.size == 16 && (0..9).all { bytes[it].toInt() == 0 } && bytes[10].toInt() == -1 && bytes[11].toInt() == -1
        return if (mapped) bytes.copyOfRange(12, 16) else bytes
    }

    fun phoneAddresses(): List<OwnAddress> = runCatching {
        Collections.list(NetworkInterface.getNetworkInterfaces()).flatMap { net ->
            Collections.list(net.inetAddresses).map { OwnAddress(unmapped(it.address), net.name, net.index) }
        }
    }.getOrDefault(emptyList())
}
