package com.shlok.ezer.core.engine.record

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File

/**
 * One recorded run: a text file with one JSON object per line, in the order things happened.
 *
 * - `recording`: version, name and settings. Always the first line.
 * - `model`: a model that took part, with its capabilities.
 * - `request`, then `piece` (streamed text), then `reply`, `error` or `stopped`, all with the same `call` number. A request holds what is
 *   new since the last request to the same model: `kept` messages are unchanged, and `system` or `tools` are left out when they are the same.
 * - `tool`, then `result`, `error` or `stopped`. `in` names the call it ran inside of.
 * - `port`: a question to the phone, answered by `result`, `error` or `stopped` as well.
 * - `given`: what came from outside, such as the goal, an answer or a new message.
 * - `made`: a random value. `clock`: reads of the clock as pairs of time and count.
 * - `end`: how the run ended.
 *
 * Fields and types a reader does not know are ignored.
 */
class Recording internal constructor(
    internal val lines: List<JsonObject>,
    /** The last line was only half written and has been left out. */
    val cut: Boolean = false,
) {
    val version: Int get() = lines.first().int("version") ?: 0
    val name: String get() = lines.first().str("name").orEmpty()
    val settings: Map<String, String> get() = lines.first().obj("settings").orEmpty().mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }

    /** False when the run was broken off, for example by a crash. */
    val complete: Boolean get() = !cut && lines.any { it.type == END }

    override fun toString(): String = lines.joinToString("") { JsonLine.write(it) + "\n" }

    fun write(file: File) {
        file.absoluteFile.parentFile?.mkdirs()
        file.writeText(toString())
    }

    companion object {
        const val VERSION = 1

        internal const val HEAD = "recording"
        internal const val MODEL = "model"
        internal const val REQUEST = "request"
        internal const val PIECE = "piece"
        internal const val REPLY = "reply"
        internal const val ERROR = "error"
        internal const val STOPPED = "stopped"
        internal const val TOOL = "tool"
        internal const val PORT = "port"
        internal const val RESULT = "result"
        internal const val GIVEN = "given"
        internal const val MADE = "made"
        internal const val CLOCK = "clock"
        internal const val END = "end"

        fun read(file: File): Recording = parse(file.readText())

        fun parse(text: String): Recording {
            val raw = text.split('\n').withIndex().filter { it.value.isNotBlank() }
            var cut = false
            val lines = raw.mapNotNull { (i, line) ->
                try {
                    Json.parseToJsonElement(line) as? JsonObject ?: throw SerializationException("not an object")
                } catch (e: SerializationException) {
                    if (i != raw.last().index) throw IllegalArgumentException("Line ${i + 1} of the recording cannot be read: ${e.message}")
                    cut = true
                    null
                }
            }
            val head = lines.firstOrNull()
            require(head?.type == HEAD) { "This is not a recording: the first line does not say so" }
            val version = head?.int("version")
            require(version != null && version <= VERSION) { "The recording has version $version, this reader knows versions up to $VERSION" }
            return Recording(lines, cut)
        }
    }
}

internal object JsonLine {
    fun write(o: JsonObject): String = escapeHalfPairs(o.toString())

    /** Half of a character pair cannot be written as UTF-8 and would come back as a question mark. A streamed piece may end with one. */
    private fun escapeHalfPairs(s: String): String {
        if (s.none(Char::isSurrogate)) return s
        return buildString(s.length) {
            var i = 0
            while (i < s.length) {
                val c = s[i]
                when {
                    !c.isSurrogate() -> append(c)
                    c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate() -> { append(c).append(s[i + 1]); i++ }
                    else -> append("\\u%04x".format(c.code))
                }
                i++
            }
        }
    }
}

internal val JsonObject.type: String? get() = str("type")
internal val JsonObject.call: Int? get() = int("call")
internal fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
internal fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.intOrNull
internal fun JsonObject.long(k: String): Long? = (this[k] as? JsonPrimitive)?.longOrNull
internal fun JsonObject.bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.booleanOrNull
internal fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject
internal fun JsonObject.list(k: String): List<JsonObject> = (this[k] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

/** The request lines of one model hold only what is new. This puts them together again. Reader and writer both use it. */
internal class RequestView {
    private var system: JsonElement? = null
    private var tools: JsonArray? = null
    private var messages: List<JsonObject> = emptyList()

    fun shorten(full: FullRequest): JsonObject = buildJsonObject {
        if (full.system != system) put("system", full.system)
        if (full.tools != tools) put("tools", full.tools)
        val kept = full.messages.zip(messages).takeWhile { (a, b) -> a == b }.size
        if (kept > 0) put("kept", kept)
        put("messages", JsonArray(full.messages.drop(kept)))
        remember(full)
    }

    fun restore(line: JsonObject): FullRequest {
        val kept = line.int("kept") ?: 0
        require(kept <= messages.size) { "Request ${line.call} keeps $kept messages, but the one before has only ${messages.size}" }
        return FullRequest(
            line["system"] ?: requireNotNull(system) { "Request ${line.call} has no system text" },
            line["tools"] as? JsonArray ?: requireNotNull(tools) { "Request ${line.call} has no tools" },
            messages.take(kept) + line.list("messages"),
        ).also(::remember)
    }

    private fun remember(full: FullRequest) {
        system = full.system
        tools = full.tools
        messages = full.messages
    }
}

internal class FullRequest(val system: JsonElement, val tools: JsonArray, val messages: List<JsonObject>)
