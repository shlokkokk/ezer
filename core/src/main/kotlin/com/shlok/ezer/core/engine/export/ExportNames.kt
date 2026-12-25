package com.shlok.ezer.core.engine.export

import java.text.Normalizer
import java.util.Locale

/** File and folder names that Android, Linux, macOS and Windows all take. */
object ExportNames {
    const val MAX_NAME = 120
    const val MAX_NAME_BYTES = 240
    private const val MAX_FOLDER = 60
    private const val MAX_ENDING = 16
    private const val MAX_ENDING_BYTES = 32

    private const val REFUSED = ":*?\"<>|"
    private const val JOINER = 0x200D
    private const val NON_JOINER = 0x200C
    private val RESERVED = setOf("CON", "PRN", "AUX", "NUL") + (listOf("COM", "LPT").flatMap { port -> "123456789\u00B9\u00B2\u00B3".map { "$port$it" } })

    fun safeFileName(name: String, fallback: String = "attachment"): String =
        clean(name, "_").let { trimmed(it) }.ifEmpty { trimmed(clean(fallback, "_")).ifEmpty { "attachment" } }.let { unreserved(trimmed(fit(it))) }

    fun folder(name: String, fallback: String): String {
        val spaced = clean(name.map { if (it.isWhitespace()) ' ' else it }.joinToString(""), " ").split(' ').filter { it.isNotEmpty() }.joinToString(" ")
        return trimmed(firstPoints(safeFileName(spaced, fallback), MAX_FOLDER))
    }

    /** Shortens to both limits and keeps the ending of the file if it has one. */
    fun fit(name: String): String = fit(name, "")

    /** [used] gets the result. Names that differ only in case count as the same, as on Windows and macOS. */
    fun unique(name: String, used: MutableSet<String>): String {
        val taken = used.mapTo(HashSet(), ::key)
        return numbered(name, 1) { key(it) !in taken }.first.also { used += it }
    }

    /** The path as it is, or an exception if it could leave its folder. */
    fun entryPath(path: String): String {
        val parts = path.split('/')
        require(path.isNotBlank() && '\\' !in path && ':' !in parts.first() && parts.none { it.isEmpty() || it == "." || it == ".." }) { "unsafe export path" }
        return path
    }

    internal fun key(name: String): String =
        Normalizer.normalize(name, Normalizer.Form.NFC).uppercase(Locale.ROOT).lowercase(Locale.ROOT)

    /** The first free name from number [from] on, and that number. */
    internal fun numbered(name: String, from: Int, free: (String) -> Boolean): Pair<String, Int> {
        var n = from
        while (true) {
            val candidate = if (n == 1) fit(name) else fit(name, " ($n)")
            if (free(candidate)) return candidate to n
            n++
        }
    }

    private fun fit(name: String, number: String): String {
        if (number.isEmpty() && points(name) <= MAX_NAME && bytes(name) <= MAX_NAME_BYTES) return name
        val dot = name.lastIndexOf('.')
        val ending = if (dot > 0) name.substring(dot).takeIf { it.length <= MAX_ENDING && bytes(it) <= MAX_ENDING_BYTES }.orEmpty() else ""
        val base = name.removeSuffix(ending)
        val maxPoints = MAX_NAME - points(ending) - number.length
        val maxBytes = MAX_NAME_BYTES - bytes(ending) - number.length
        if (points(base) <= maxPoints && bytes(base) <= maxBytes) return shortened(base) + number + ending
        var end = 0
        var count = 0
        var size = 0
        while (end < base.length) {
            val point = base.codePointAt(end)
            count++
            size += bytes(point)
            if (count > maxPoints || size > maxBytes) break
            end += Character.charCount(point)
        }
        return shortened(base.substring(0, end)) + number + ending
    }

    /** What is in front of a number or an ending does not end in a space, a dot or a joiner. */
    private fun shortened(base: String) = base.trimEnd(::loose).ifEmpty { base }

    private fun clean(name: String, replacement: String): String = buildString(name.length) {
        var i = 0
        var replaced = false
        while (i < name.length) {
            val point = name.codePointAt(i)
            i += Character.charCount(point)
            if (point < 128 && point.toChar() in REFUSED) {
                if (!replaced) append(replacement)
                replaced = true
                continue
            }
            if (dropped(point) && !(point == JOINER || point == NON_JOINER) || point == '/'.code || point == '\\'.code) continue
            // Joiners belong to Persian words and family emoji. Next to plain letters they only hide something.
            if ((point == JOINER || point == NON_JOINER) && !(isEmpty().not() && last().code > 127 && i < name.length && name[i].code > 127 && !dropped(name.codePointAt(i)))) continue
            replaced = false
            appendCodePoint(point)
        }
    }

    private fun dropped(point: Int): Boolean = when (Character.getType(point).toByte()) {
        Character.CONTROL, Character.FORMAT, Character.SURROGATE, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> true
        else -> false
    }

    private fun trimmed(name: String): String = name.trimStart { it == '.' || it.isWhitespace() }.trimEnd(::loose)

    /** Nothing a name may end in. A joiner is left over when the name is cut behind it. */
    private fun loose(ch: Char) = ch == '.' || ch.isWhitespace() || ch.code == JOINER || ch.code == NON_JOINER

    private fun unreserved(name: String): String =
        if (name.substringBefore('.').trimEnd().uppercase(Locale.ROOT) in RESERVED) fit("_$name") else name

    private fun firstPoints(text: String, max: Int): String = if (points(text) <= max) text else text.substring(0, text.offsetByCodePoints(0, max))

    private fun points(text: String) = text.codePointCount(0, text.length)

    private fun bytes(text: String): Int {
        var sum = 0
        var i = 0
        while (i < text.length) {
            val point = text.codePointAt(i)
            sum += bytes(point)
            i += Character.charCount(point)
        }
        return sum
    }

    private fun bytes(point: Int): Int = if (point < 0x80) 1 else if (point < 0x800) 2 else if (point < 0x10000) 3 else 4
}

/** Gives every name once. Remembers the last number of each name, so thousands of equal names stay quick. */
internal class UniqueNames {
    private val used = HashSet<String>()
    private val next = HashMap<String, Int>()

    fun take(name: String): String {
        val key = ExportNames.key(name)
        val (free, number) = ExportNames.numbered(name, next[key] ?: 1) { ExportNames.key(it) !in used }
        used += ExportNames.key(free)
        next[key] = number + 1
        return free
    }
}
