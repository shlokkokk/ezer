package com.shlok.ezer.core.engine.agent.context

import com.shlok.ezer.core.engine.model.TokenEstimate
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.screen.observation.ObsForm
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Null when [text] is no object. */
internal fun jsonObjectIn(text: String): JsonObject? = try { Json.parseToJsonElement(text) as? JsonObject } catch (_: SerializationException) { null }

/** Takes out of older steps what is of no use any more: screens that have changed, pictures and long texts. What the user said is never touched. */
object HistoryPruner {
    const val OMITTED = "(screen read earlier, omitted; read it again if needed)"
    const val OMITTED_IMAGE = "(old image omitted)"
    const val OMITTED_READ = "(content read earlier, omitted; read it again with nextOffset, path and so on if needed)"
    const val BIG_RESULT_TOKENS = 1_000
    fun olderImage(imageId: Int) = "(earlier screen image omitted; to see it again use view_past_screens with ids [$imageId])"

    /** The last [window] calls stay as they are. */
    data class Cut(val window: Int) {
        init { require(window > 0) { "need window >= 1" } }
        fun before(rounds: Int): Int = maxOf(rounds - window, 0)
    }
    val LAST = Cut(1)

    private const val SCREEN = "screen"
    private const val LONG = 300

    /** Says how a step went, so it always stays. */
    private val OUTCOME = setOf("ok", "error", "message", "recoverable", "exitCode")
    private val ELEMENTS = setOf("elements", "tree", ScreenElementTable.KEY)
    private val LOOKS = setOf(Verb.Observe, Verb.ListElements)

    /** Read once and used for the whole task. */
    private val LASTING = setOf(Verb.KnowledgeSearch, Verb.KnowledgeRead, Verb.SkillSearch, Verb.SkillRead, Verb.MemorySearch)

    private class Rounds(messages: List<Message>, tools: ToolIndex) {
        val verbs: Map<String, Verb?> = messages.flatMap { it.parts }.filterIsInstance<Part.ToolCall>().associate { it.id to tools.verb(it.name) }

        /** The calls whose result has a screen in it, and whether that is a whole one. */
        val screens: Map<String, Boolean> = messages.flatMap { it.parts }.filterIsInstance<Part.ToolResult>().filter { "\"$SCREEN\":{" in it.content }
            .mapNotNull { r -> (jsonObjectIn(r.content)?.get(SCREEN) as? JsonObject)?.let { r.callId to (it["full"] == JsonPrimitive(true)) } }.toMap()

        fun isWholeScreen(p: Part) = p is Part.ToolResult && (verbs[p.callId] in LOOKS || screens[p.callId] == true)
    }

    fun prune(input: List<Message>, tools: ToolIndex, cut: Cut): List<Message> {
        val calls = input.indices.filter { i -> input[i].role == Role.Assistant && input[i].parts.any { it is Part.ToolCall } }
        val from = calls.getOrNull(cut.before(calls.size)) ?: return input
        if (from == calls.first()) return input
        val rounds = Rounds(input, tools)
        // Later screens may only tell what changed since the last whole one.
        val base = (from - 1 downTo 0).firstOrNull { input[it].parts.any(rounds::isWholeScreen) }
        return input.mapIndexed { i, m ->
            if (i >= from || i == base || m.author == Author.User) m
            else m.changed { p -> if (p is Part.Image) gone(p) else if (p is Part.ToolResult) p.changed(shorter(p, rounds)) else p }
        }
    }

    private fun gone(p: Part.Image) = Part.Text(p.screenshotId?.let(::olderImage) ?: OMITTED_IMAGE)

    private fun shorter(p: Part.ToolResult, rounds: Rounds): String {
        val verb = rounds.verbs[p.callId]
        val forms = p.reads.map { it.form }
        return when {
            verb in LASTING || ObsForm.UserSaid in forms -> p.content
            p.callId in rounds.screens -> p.content.edited { it + (SCREEN to JsonPrimitive(OMITTED)) } ?: p.content
            verb in LOOKS || verb == Verb.Diagnose || ObsForm.Interface in forms -> p.content.edited { o -> o.mapValues { (k, v) -> if (k in ELEMENTS || isLong(k, v)) JsonPrimitive(OMITTED) else v } } ?: p.content
            verb == Verb.ViewPastScreens -> p.content.edited(::withoutPastElements) ?: p.content
            else -> withoutLongText(p.content)
        }
    }

    private fun withoutPastElements(o: JsonObject): Map<String, JsonElement> {
        val shots = o["screenshots"] as? JsonArray ?: return o
        return o + ("screenshots" to JsonArray(shots.map { if (it is JsonObject && "elementsText" in it) JsonObject(it + ("elementsText" to JsonPrimitive(OMITTED))) else it }))
    }

    private fun isBig(p: Part) = p is Part.ToolResult && TokenEstimate.of(p.content) > BIG_RESULT_TOKENS
    private fun isLong(key: String, v: JsonElement) = key !in OUTCOME && (if (v !is JsonPrimitive) v.toString() else if (v.isString) v.content else "").length > LONG

    /** Something that is no object is left out as a whole. */
    private fun withoutLongText(content: String): String =
        if (TokenEstimate.of(content) <= BIG_RESULT_TOKENS) content
        else content.edited { o -> o.mapValues { (k, v) -> if (isLong(k, v)) JsonPrimitive(OMITTED_READ) else v } } ?: OMITTED_READ

    /** The last way out: also long results of the latest steps go, the newest first, until it [fits]. */
    fun shrinkOversized(messages: List<Message>, fits: (List<Message>) -> Boolean): List<Message> {
        val out = messages.toMutableList()
        for (i in out.indices.reversed()) {
            if (out[i].author == Author.User || out[i].parts.none(::isBig)) continue
            if (fits(out)) break
            out[i] = out[i].changed { if (it is Part.ToolResult) it.changed(withoutLongText(it.content)) else it }
        }
        return out
    }

    /** Leaves out the oldest pictures that are more than a model takes. */
    fun limitImages(messages: List<Message>, maxImages: Int): List<Message> {
        require(maxImages >= 0) { "maxImages cannot be negative" }
        var over = messages.sumOf { m -> m.parts.count { it is Part.Image } } - maxImages
        if (over <= 0) return messages
        return messages.map { m -> if (m.author == Author.User) m else m.changed { p -> if (p is Part.Image && over > 0) { over--; gone(p) } else p } }
    }

    private fun String.edited(how: (JsonObject) -> Map<String, JsonElement>): String? = jsonObjectIn(this)?.let { JsonObject(how(it)).toString() }
    private fun Part.ToolResult.changed(text: String) = if (text == content) this else copy(content = text)
    private inline fun Message.changed(how: (Part) -> Part): Message = parts.map(how).let { if (it == parts) this else copy(parts = it) }
}
