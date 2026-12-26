package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.screen.observation.ObsForm
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put

object HistoryPruner {
    const val BIG_RESULT_TOKENS = 1_000
    const val LONG_TEXT = 300
    const val OMITTED_IMAGE = "[Earlier image omitted to save context]"

    val LAST = Cut(1)

    data class Cut(val window: Int)

    enum class Strategy { Interface, IfBig, Never }

    val BY_FORM: Map<ObsForm, Strategy> = mapOf(
        ObsForm.Interface to Strategy.Interface,
        ObsForm.Page to Strategy.IfBig,
        ObsForm.Command to Strategy.IfBig,
        ObsForm.File to Strategy.IfBig,
        ObsForm.Reply to Strategy.IfBig,
        ObsForm.Fact to Strategy.IfBig,
        ObsForm.Image to Strategy.IfBig,
        ObsForm.UserSaid to Strategy.Never,
    )

    val REFERENCE_VERBS: Set<Verb> = setOf(
        Verb.KnowledgeSearch,
        Verb.KnowledgeRead,
        Verb.SkillSearch,
        Verb.SkillRead,
        Verb.MemorySearch,
    )

    private val DROP_KEYS = setOf("screen", "elements", "elementTables", "tree", "elementsText")
    private val KEEP_KEYS = setOf("ok", "error", "message", "status", "outcome", "summary", "changed", "app", "url", "title")
    private val json = Json { ignoreUnknownKeys = true }

    fun olderImage(id: Int?): String =
        if (id != null) "[Earlier image #$id omitted to save context]" else OMITTED_IMAGE

    fun prune(
        history: List<Message>,
        cut: Cut = LAST,
        toolNameOf: (callId: String) -> String? = { null },
        formOf: (callId: String) -> ObsForm? = { null },
        isReferenceVerb: (toolName: String?) -> Boolean = { false },
    ): List<Message> {
        val line = roundLine(history, cut.window)
        if (line <= 0) return history
        val anchorIndex = findLatestInterfaceAnchor(history, line)

        return history.mapIndexed { idx, msg ->
            if (idx >= line || idx == anchorIndex || msg.author == Author.User) return@mapIndexed msg
            val newParts = msg.parts.map { part ->
                when (part) {
                    is Part.Image -> Part.Text(olderImage(part.screenshotId))
                    is Part.ToolResult -> pruneToolResult(part, toolNameOf(part.callId), formOf(part.callId), isReferenceVerb)
                    else -> part
                }
            }
            if (newParts == msg.parts) msg else msg.copy(parts = newParts)
        }
    }

    /**
     * Walks messages in reverse order and shrinks any ToolResult larger than [BIG_RESULT_TOKENS]
     * until total token estimate is <= [maxTokens].
     */
    fun shrinkOversized(messages: List<Message>, maxTokens: Int): List<Message> {
        if (TokenEstimate.of(messages) <= maxTokens) return messages
        val out = messages.toMutableList()
        var current = TokenEstimate.of(out)
        for (i in out.lastIndex downTo 0) {
            if (current <= maxTokens) break
            val msg = out[i]
            if (msg.author == Author.User) continue
            var changed = false
            val newParts = msg.parts.map { part ->
                if (part is Part.ToolResult && TokenEstimate.of(part.content) > BIG_RESULT_TOKENS && current > maxTokens) {
                    val shrunk = shrinkJsonOrText(part.content, forceAggressive = true)
                    if (shrunk != part.content) {
                        val delta = TokenEstimate.of(part.content) - TokenEstimate.of(shrunk)
                        current -= delta
                        changed = true
                        part.copy(content = shrunk)
                    } else {
                        part
                    }
                } else {
                    part
                }
            }
            if (changed) {
                out[i] = msg.copy(parts = newParts)
            }
        }
        return out
    }

    /**
     * Replaces oldest non-user [Part.Image] parts with placeholder text until total image count <= [maxImages].
     */
    fun limitImages(messages: List<Message>, maxImages: Int): List<Message> {
        if (maxImages >= Int.MAX_VALUE) return messages
        val total = messages.sumOf { m -> m.parts.count { it is Part.Image } }
        if (total <= maxImages) return messages
        var toDrop = total - maxImages
        val out = messages.toMutableList()
        for (i in out.indices) {
            if (toDrop <= 0) break
            val msg = out[i]
            if (msg.author == Author.User) continue
            var changed = false
            val newParts = msg.parts.map { part ->
                if (part is Part.Image && toDrop > 0) {
                    toDrop--
                    changed = true
                    Part.Text(olderImage(part.screenshotId))
                } else {
                    part
                }
            }
            if (changed) {
                out[i] = msg.copy(parts = newParts)
            }
        }
        return out
    }

    private fun pruneToolResult(
        part: Part.ToolResult,
        toolName: String?,
        form: ObsForm?,
        isReferenceVerb: (String?) -> Boolean,
    ): Part.ToolResult {
        if (isReferenceVerb(toolName)) return part
        val strategy = form?.let { BY_FORM[it] } ?: Strategy.IfBig
        return when (strategy) {
            Strategy.Never -> part
            Strategy.Interface -> {
                val shrunk = shrinkJsonOrText(part.content, forceAggressive = false)
                if (shrunk == part.content) part else part.copy(content = shrunk)
            }
            Strategy.IfBig -> {
                if (TokenEstimate.of(part.content) <= BIG_RESULT_TOKENS) return part
                val shrunk = shrinkJsonOrText(part.content, forceAggressive = false)
                if (shrunk == part.content) part else part.copy(content = shrunk)
            }
        }
    }

    private fun shrinkJsonOrText(raw: String, forceAggressive: Boolean): String {
        val parsed = try {
            json.parseToJsonElement(raw) as? JsonObject
        } catch (_: Exception) {
            null
        }
        if (parsed == null) {
            return if (raw.length > LONG_TEXT) {
                raw.take(LONG_TEXT) + "... (pruned ${raw.length - LONG_TEXT} chars)"
            } else {
                raw
            }
        }
        val out = LinkedHashMap<String, JsonElement>()
        var changed = false
        for ((k, v) in parsed) {
            if (k in DROP_KEYS) {
                out[k] = JsonPrimitive("[pruned]")
                changed = true
                continue
            }
            if (k !in KEEP_KEYS && v is JsonPrimitive && v.isString && v.content.length > LONG_TEXT) {
                val limit = if (forceAggressive) LONG_TEXT / 2 else LONG_TEXT
                out[k] = JsonPrimitive(v.content.take(limit) + "... (pruned)")
                changed = true
            } else if (forceAggressive && k !in KEEP_KEYS && v.toString().length > LONG_TEXT) {
                out[k] = JsonPrimitive("[pruned]")
                changed = true
            } else {
                out[k] = v
            }
        }
        return if (changed) JsonObject(out).toString() else raw
    }

    private fun roundLine(history: List<Message>, keepRounds: Int): Int {
        if (keepRounds <= 0) return history.size
        var seenRounds = 0
        for (i in history.lastIndex downTo 0) {
            if (history[i].parts.any { it is Part.ToolCall }) {
                seenRounds++
                if (seenRounds >= keepRounds) return i
            }
        }
        return 0
    }

    private fun findLatestInterfaceAnchor(history: List<Message>, before: Int): Int {
        for (i in (before - 1) downTo 0) {
            val hasScreen = history[i].parts.any { p ->
                p is Part.ToolResult && ("\"elements\"" in p.content || "\"elementTables\"" in p.content || "\"screen\"" in p.content)
            }
            if (hasScreen) return i
        }
        return -1
    }
}
