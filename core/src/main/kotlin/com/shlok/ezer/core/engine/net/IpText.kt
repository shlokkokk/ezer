package com.shlok.ezer.core.engine.net

/** IP addresses in text form. Never asks a name server. */
internal object IpText {
    /** An address in its normal spelling as 4 or 16 bytes. An IPv4 address mapped into IPv6 comes back as its 4 bytes. */
    fun parse(text: String): ByteArray? = when {
        ':' in text -> v6(text.substringBefore('%'))?.let(::unmapped)
        else -> v4(text)
    }

    /** Also the short, octal and hex spellings some resolvers accept: `127.1`, `0x7f.0.0.1`, `2130706433`. */
    fun parseLoose(text: String): ByteArray? = parse(text) ?: looseV4(text)

    /** True for every text a resolver could take for an IPv4 number, also a broken one. */
    fun looksNumeric(host: String): Boolean {
        val last = host.trimEnd('.').substringAfterLast('.')
        return last.isNotEmpty() && (last.all { it in '0'..'9' } || HEX.matches(last))
    }

    fun unmapped(ip: ByteArray): ByteArray =
        if (ip.size == 16 && (0..9).all { ip[it] == ZERO } && ip[10] == ONES && ip[11] == ONES) ip.copyOfRange(12, 16) else ip

    private fun v4(text: String): ByteArray? {
        val parts = text.split('.')
        if (parts.size != 4) return null
        // A leading zero means octal to some resolvers and nothing to others, so it is no normal spelling.
        val numbers = parts.map { p ->
            if (p.length !in 1..3 || p.any { it !in '0'..'9' } || (p.length > 1 && p[0] == '0')) return null
            p.toInt().takeIf { it <= 255 } ?: return null
        }
        return ByteArray(4) { numbers[it].toByte() }
    }

    private fun looseV4(text: String): ByteArray? {
        val parts = text.split('.')
        if (parts.size > 4) return null
        val numbers = parts.map { number(it) ?: return null }
        if (numbers.dropLast(1).any { it > 255 }) return null
        val lastBytes = 5 - numbers.size
        if (numbers.last() >= 1L shl (8 * lastBytes)) return null
        val value = numbers.dropLast(1).foldIndexed(numbers.last()) { i, sum, n -> sum or (n shl (8 * (3 - i))) }
        return ByteArray(4) { (value shr (8 * (3 - it))).toByte() }
    }

    private fun number(part: String): Long? = when {
        HEX.matches(part) -> part.drop(2).ifEmpty { "0" }.toLongOrNull(16)
        part.isEmpty() || part.any { it !in '0'..'9' } -> null
        part.length > 1 && part[0] == '0' -> part.toLongOrNull(8)
        else -> part.toLongOrNull()
    }

    private fun v6(text: String): ByteArray? {
        val halves = text.split("::")
        if (halves.size > 2) return null
        val head = groups(halves[0], last = halves.size == 1) ?: return null
        val tail = if (halves.size == 2) groups(halves[1], last = true) ?: return null else emptyList()
        val missing = 8 - head.size - tail.size
        if (if (halves.size == 1) missing != 0 else missing < 1) return null
        val all = head + List(missing) { 0 } + tail
        return ByteArray(16) { i -> (all[i / 2] shr (if (i % 2 == 0) 8 else 0)).toByte() }
    }

    private fun groups(text: String, last: Boolean): List<Int>? {
        if (text.isEmpty()) return emptyList()
        val parts = text.split(':')
        return parts.flatMapIndexed { i, p ->
            if (last && i == parts.lastIndex && '.' in p) {
                val v4 = v4(p) ?: return null
                listOf(pair(v4[0], v4[1]), pair(v4[2], v4[3]))
            } else {
                if (p.length !in 1..4 || p.any { Character.digit(it, 16) < 0 || it.code > 127 }) return null
                listOf(p.toInt(16))
            }
        }
    }

    private fun pair(a: Byte, b: Byte) = ((a.toInt() and 0xFF) shl 8) or (b.toInt() and 0xFF)

    private const val ZERO: Byte = 0
    private const val ONES: Byte = -1
    private val HEX = Regex("0[xX][0-9a-fA-F]*")
}
