package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.engine.workspace.CheckedFile
import com.shlok.ezer.core.engine.workspace.FileGate
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put

/** `read_file` for text: by bytes or by lines. */
internal class TextReader(private val gate: FileGate) {

    fun bytes(place: FilePlace, offset: Long, limit: Int): ToolExecution = opened(place) { file ->
        val size = file.size
        val start = file.read(0, SNIFF)
        if (FileTypes.picture(start) != null) return@opened notText(place.path, size, start)
        val at = minOf(offset, size)
        // Enough in front and behind to find whole characters, also when the limit is smaller than one.
        val raw = file.read(at, minOf(size - at, maxOf(limit, ONE_CHARACTER).toLong()).toInt())
        val skip = if (at > 0) tails(raw) else 0
        val from = at + skip
        val room = raw.copyOfRange(skip, raw.size)
        val end = wholeEnd(room, limit - skip, toTheEnd = from + room.size >= size)
        val text = decode(room, end) ?: return@opened notText(place.path, size, start)
        val next = from + end
        ok {
            put("path", place.path); put("size", size); put("offset", offset); put("content", text)
            put("eof", next >= size)
            if (next < size) put("nextOffset", next)
            hash(file)
        }
    }

    /** Never more than [MAX_LINES_BYTES]: one line of a data file can be larger than all that a model can read. */
    fun lines(place: FilePlace, startLine: Int, lineCount: Int): ToolExecution = opened(place) { file ->
        if (file.size > MAX_WHOLE) {
            return@opened fail("file_too_large", "${place.path} is over ${MAX_WHOLE shr 20} MB; read it by bytes with offset and limit, or use search_files.")
        }
        val all = file.read(0, file.size.toInt())
        if (decode(all) == null) return@opened notText(place.path, file.size, all.copyOf(minOf(all.size, SNIFF)))
        val starts = ArrayList<Int>()
        if (all.isNotEmpty()) starts += 0
        for (i in 0 until all.size - 1) if (all[i] == NEW_LINE) starts += i + 1
        val total = starts.size
        val first = minOf(startLine, total + 1)
        val from = starts.getOrElse(first - 1) { all.size }
        var shown = minOf(lineCount, total - first + 1)
        while (shown > 1 && ends(starts, all, first + shown - 1) - from > MAX_LINES_BYTES) shown--
        val end = if (shown == 0) from else ends(starts, all, first + shown - 1)
        val cutTo = if (end - from > MAX_LINES_BYTES) from + wholeCharacters(all.copyOfRange(from, from + MAX_LINES_BYTES), MAX_LINES_BYTES) else end
        val text = String(all, from, cutTo - from, Charsets.UTF_8)
        val after = first + shown
        ok {
            put("path", place.path); put("size", file.size); put("startLine", first); put("lineCount", shown); put("totalLines", total); put("content", text)
            put("sha256", sha256(all))
            put("eof", after > total && cutTo == end)
            if (after <= total) put("nextLine", after)
            if (cutTo < end) {
                put("nextOffset", cutTo)
                put("hint", "Line $first is ${end - from} bytes long and was cut. Read on with offset $cutTo instead of startLine, or search it with search_files.")
            }
        }
    }

    private fun ends(starts: List<Int>, all: ByteArray, line: Int) = starts.getOrElse(line) { all.size }

    private fun opened(place: FilePlace, block: (CheckedFile) -> ToolExecution): ToolExecution =
        naming(place.path) { gate.openRead(place.root, place.rel) }.use(block)

    private fun JsonObjectBuilder.hash(file: CheckedFile) {
        if (file.size <= MAX_WHOLE) put("sha256", sha256(file.read(0, file.size.toInt())))
    }

    companion object {
        const val MAX_WHOLE = 16L shl 20
        const val MAX_LINES_BYTES = 262_144
        const val SNIFF = 16
        const val ONE_CHARACTER = 4
        private const val NEW_LINE = '\n'.code.toByte()
    }
}

/** How many bytes at the start belong to a character that began before. */
internal fun tails(bytes: ByteArray): Int {
    var skip = 0
    while (skip < minOf(bytes.size, 3) && bytes[skip].toInt() and 0xC0 == 0x80) skip++
    return skip
}

/** Where to end after about [limit] bytes so that no character is cut. At least one goes along, otherwise reading would never get on. */
internal fun wholeEnd(bytes: ByteArray, limit: Int, toTheEnd: Boolean): Int {
    if (toTheEnd && limit >= bytes.size) return bytes.size
    val end = wholeCharacters(bytes, minOf(limit, bytes.size).coerceAtLeast(0))
    return if (end > 0 || bytes.isEmpty()) end else (1..minOf(TextReader.ONE_CHARACTER, bytes.size)).firstOrNull { wholeCharacters(bytes, it) == it } ?: bytes.size
}

internal fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** The text of the first [count] bytes, or null when it is none. */
internal fun decode(bytes: ByteArray, count: Int = bytes.size): String? {
    for (i in 0 until count) if (bytes[i] == 0.toByte()) return null
    return try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes, 0, count)).toString()
    } catch (_: CharacterCodingException) {
        null
    }
}

internal fun notText(path: String, size: Long, start: ByteArray): ToolExecution {
    val type = FileTypes.of(path, start)
    val lead = if (type.startsWith("image/")) "This is an image, not text." else "This file is not UTF-8 text."
    val told = fail("not_text", "$lead $path is $size bytes ($type); its content is not returned.").content
    return ToolExecution(JsonObject(told + mapOf("size" to JsonPrimitive(size), "type" to JsonPrimitive(type))))
}
