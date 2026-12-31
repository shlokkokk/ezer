package com.shlok.ezer.core.engine.sandbox

import java.io.EOFException
import java.io.IOException
import java.io.InputStream

internal enum class TarKind { File, Folder, SymbolicLink, HardLink, Other }

internal class TarEntry(val name: String, val kind: TarKind, val target: String, val size: Long, val mode: Int)

/** Reads a tar stream entry by entry: plain, GNU long names and PAX headers. It only reads, it never touches the disk. */
internal class TarReader(private val input: InputStream) {
    private val block = ByteArray(BLOCK)
    private var left = 0L
    private var padding = 0

    /** The next entry, or null at the end. What was not read of the last one is skipped. */
    fun next(): TarEntry? {
        var longName: String? = null
        var longTarget: String? = null
        var pax = emptyMap<String, String>()
        var extras = 0
        while (true) {
            skipRest()
            if (!readBlock()) return null
            if (block.all { it == 0.toByte() }) return null
            checkSum()
            val type = block[156].toInt().toChar()
            val size = pax["size"]?.takeIf { type !in "xgLK" }?.let(::paxSize) ?: number(124, 12)
            if (size < 0) throw UnsafeImageException("an entry has a negative size")
            val hasData = type !in "123456"
            left = if (hasData) size else 0
            padding = ((BLOCK - left % BLOCK) % BLOCK).toInt()
            if (type in "xgLK" && ++extras > MAX_EXTRAS) throw UnsafeImageException("too many headers before one entry")
            when (type) {
                'L' -> longName = cString(smallBody())
                'K' -> longTarget = cString(smallBody())
                'x' -> pax = pax + paxFields(smallBody())
                'g' -> smallBody() // Holds for all entries: times and comments, nothing that is used here.
                else -> return TarEntry(
                    name = pax["path"] ?: longName ?: plainName(),
                    kind = kind(type),
                    target = pax["linkpath"] ?: longTarget ?: text(157, 100),
                    size = left,
                    mode = (number(100, 8) and 0xFFF).toInt(),
                )
            }
        }
    }

    /** Reads from the body of the current entry; -1 at its end. */
    fun read(into: ByteArray): Int {
        if (left == 0L) return -1
        val n = input.read(into, 0, minOf(left, into.size.toLong()).toInt())
        if (n < 0) throw EOFException("the archive ends in the middle of a file")
        left -= n
        return n
    }

    private fun kind(type: Char) = when (type) {
        '0', '\u0000', '7' -> TarKind.File
        '5' -> TarKind.Folder
        '2' -> TarKind.SymbolicLink
        '1' -> TarKind.HardLink
        else -> TarKind.Other
    }

    private fun plainName(): String {
        val name = text(0, 100)
        val folder = if (text(257, 5) == "ustar" && block[262] == 0.toByte()) text(345, 155) else ""
        return if (folder.isEmpty()) name else "$folder/$name"
    }

    private fun skipRest() {
        var rest = left + padding
        left = 0
        padding = 0
        while (rest > 0) {
            val n = input.read(scrap, 0, minOf(rest, scrap.size.toLong()).toInt())
            if (n < 0) throw EOFException("the archive ends in the middle of a file")
            rest -= n
        }
    }

    private val scrap = ByteArray(16 * 1024)

    private fun readBlock(): Boolean {
        val n = input.readNBytesInto(block)
        if (n == 0) return false
        if (n < BLOCK) throw EOFException("the archive ends in the middle of a header")
        return true
    }

    private fun smallBody(): ByteArray {
        if (left > MAX_HEADER) throw UnsafeImageException("a header is too large")
        val body = ByteArray(left.toInt())
        if (input.readNBytesInto(body) < body.size) throw EOFException("the archive ends in the middle of a header")
        left = 0
        return body
    }

    private fun checkSum() {
        val told = number(148, 8)
        val sum = block.indices.sumOf { if (it in 148..155) 32 else block[it].toInt() and 0xFF }
        if (told != sum.toLong()) throw IOException("not a tar archive, or it is damaged")
    }

    /** Octal text, or binary when the first bit is set (sizes over 8 GiB). */
    private fun number(at: Int, length: Int): Long {
        if (block[at].toInt() and 0x80 != 0) {
            var n = (block[at].toLong() and 0x7F)
            for (i in at + 1 until at + length) {
                if (n > Long.MAX_VALUE shr 8) throw UnsafeImageException("a number is too large")
                n = (n shl 8) or (block[i].toLong() and 0xFF)
            }
            return n
        }
        val digits = text(at, length).trim(' ')
        if (digits.isEmpty()) return 0
        return digits.toLongOrNull(8) ?: throw IOException("a number in the archive is damaged")
    }

    private fun text(at: Int, length: Int): String = cString(block.copyOfRange(at, at + length))

    private fun cString(bytes: ByteArray): String {
        val end = bytes.indexOf(0).let { if (it < 0) bytes.size else it }
        return String(bytes, 0, end, Charsets.UTF_8)
    }

    private fun paxSize(text: String) = text.toLongOrNull() ?: throw IOException("a size in the archive is damaged")

    /** Lines of the form "<length> <key>=<value>\n", where the length counts the whole line. */
    private fun paxFields(body: ByteArray): Map<String, String> {
        val out = HashMap<String, String>()
        var at = 0
        while (at < body.size) {
            val space = (at until minOf(body.size, at + 12)).firstOrNull { body[it] == ' '.code.toByte() } ?: throw badPax()
            val length = String(body, at, space - at, Charsets.US_ASCII).toIntOrNull() ?: throw badPax()
            val end = at.toLong() + length
            if (end > body.size || end < space + 2) throw badPax()
            val line = String(body, space + 1, end.toInt() - space - 2, Charsets.UTF_8)
            val equals = line.indexOf('=')
            if (equals < 1) throw badPax()
            out[line.substring(0, equals)] = line.substring(equals + 1)
            at = end.toInt()
        }
        return out
    }

    private fun badPax() = IOException("a header in the archive is damaged")

    private companion object {
        const val BLOCK = 512
        const val MAX_HEADER = 1L shl 20
        const val MAX_EXTRAS = 16
    }
}

/** `InputStream.readNBytes` needs a newer Android than the app supports. */
private fun InputStream.readNBytesInto(into: ByteArray): Int {
    var have = 0
    while (have < into.size) {
        val n = read(into, have, into.size - have)
        if (n < 0) break
        have += n
    }
    return have
}
