package com.shlok.ezer.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

object LeakedToolMarkup {
    data class Invocation(val name: String, val argsJson: String)

    
    data class Scan(val text: String, val calls: List<Invocation>)

    
    private const val B = "[\uFF5C|]"

    private fun bars(prefix: String) = prefix + B + "{1,2}\\s*DSML\\s*" + B + "{1,2}"

    private val INVOKE = Regex(
        bars("<") + "\\s*invoke\\s+name\\s*=\\s*\"([^\"]*)\"\\s*>(.*?)</" + B + "{1,2}\\s*DSML\\s*" + B + "{1,2}\\s*invoke\\s*>",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val PARAM = Regex(
        bars("<") + "\\s*parameter\\s+name\\s*=\\s*\"([^\"]*)\"(?:\\s+string\\s*=\\s*\"(true|false)\")?\\s*>(.*?)</" +
            B + "{1,2}\\s*DSML\\s*" + B + "{1,2}\\s*parameter\\s*>",
        RegexOption.DOT_MATCHES_ALL,
    )

    
    private val TAG = Regex("</?" + B + "{1,2}\\s*DSML\\s*" + B + "{1,2}[^>]*>")

    
    private val TOOL_CALL_BLOCK = Regex(
        "<tool_call>\\s*(.*?)\\s*</tool_call>",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val PIPE_TOOL_CALL_BLOCK = Regex(
        "<" + B + "{1,2}tool_call" + B + "{1,2}\\s*>(.*?)</" + B + "{1,2}tool_call" + B + "{1,2}\\s*>",
        RegexOption.DOT_MATCHES_ALL,
    )

    private val json = Json { ignoreUnknownKeys = true }

    
    private val PARTIAL_TAIL = Regex("^/?" + B + "{1,2}\\s*(?:D(?:S(?:M(?:L.*)?)?)?)?$", RegexOption.DOT_MATCHES_ALL)

    
    fun stripMarkup(text: String, offered: Set<String>? = null): String = scan(text, offered).text

    /**
     * Takes calls written as text out of [text]. Only names in [offered] count (null: any name), and nothing inside Markdown
     * code: a page or an explanation that quotes a call must stay text. When no tool is offered, a call is dropped, not made.
     */
    fun scan(text: String, offered: Set<String>? = null): Scan {
        if (text.isEmpty()) return Scan(text, emptyList())
        val calls = mutableListOf<Invocation>()
        var rest = if ("DSML" in text || "tool_call" in text) takeCalls(text, offered, calls) else text

        val lt = rest.lastIndexOf('<')
        if (lt >= 0) {
            val tail = rest.substring(lt + 1)
            if (!tail.contains('>') && PARTIAL_TAIL.matches(tail)) {
                rest = rest.substring(0, lt)
            }
        }
        if (calls.isEmpty() && rest == text) return Scan(text, emptyList())
        rest = rest.lines().joinToString("\n") { it.trimEnd() }.replace(Regex("\n{3,}"), "\n\n").trim()
        return Scan(rest, calls)
    }

    
    fun repair(reply: ModelReply, offered: Set<String>? = null): ModelReply {
        if (reply.parts.none { it is Part.Text || it is Part.Thinking }) return reply
        val out = mutableListOf<Part>()
        val calls = mutableListOf<Part.ToolCall>()
        var changed = false
        for (p in reply.parts) {
            if (p is Part.Thinking) {
                val cleaned = stripMarkup(p.text, offered)
                if (cleaned != p.text) changed = true
                if (cleaned.isNotEmpty()) out += Part.Thinking(cleaned)
                continue
            }
            if (p !is Part.Text) {
                out += p
                continue
            }
            val scan = scan(p.text, offered)
            if (scan.text != p.text || scan.calls.isNotEmpty()) changed = true
            if (scan.text.isNotEmpty()) out += Part.Text(scan.text)
            scan.calls.forEach { c -> calls += Part.ToolCall(callId(c, calls.size), c.name, c.argsJson) }
        }
        if (!changed) return reply
        out += calls
        return ModelReply(out, if (calls.isEmpty()) reply.stopReason else StopReason.ToolUse, reply.usage)
    }

    private class Piece(val text: String, val verbatim: Boolean)

    private fun takeCalls(text: String, offered: Set<String>?, calls: MutableList<Invocation>): String {
        val pieces = mutableListOf<Piece>()
        val code = MarkdownCode(text)
        var refused = false
        var at = 0
        var call = nextCall(text, 0)
        while (true) {
            val span = code.next(at)
            val next = call
            if (span != null && (next == null || span.first < next.range.first)) {
                // A stray backtick before a call pairs with one inside its arguments. That does not make the call a quote.
                val stray = next != null && next.range.first <= span.last && span.last < next.range.last &&
                    !code.fenced(span) && invocationsOf(next).isNotEmpty()
                if (!stray) {
                    pieces += Piece(text.substring(at, span.first), false)
                    pieces += Piece(text.substring(span), true)
                    at = span.last + 1
                    if (next != null && next.range.first < at) call = nextCall(text, at)
                    continue
                }
            }
            if (next == null) break
            pieces += Piece(text.substring(at, next.range.first), false)
            val found = invocationsOf(next)
            if (found.isEmpty()) {
                pieces += Piece(next.value, false)
            } else if (code.indented(next.range.first) || (!offered.isNullOrEmpty() && found.any { it.name !in offered })) {
                refused = true
                pieces += Piece(next.value, true)
            } else {
                if (offered == null || offered.isNotEmpty()) calls += found
                pieces += Piece(" ", true)
            }
            at = next.range.last + 1
            call = nextCall(text, at)
        }
        pieces += Piece(text.substring(at), false)
        return pieces.joinToString("") { if (it.verbatim || refused) it.text else TAG.replace(it.text, " ") }
    }

    private fun nextCall(text: String, from: Int): MatchResult? =
        listOf(INVOKE, TOOL_CALL_BLOCK, PIPE_TOOL_CALL_BLOCK).mapNotNull { it.find(text, from) }.minByOrNull { it.range.first }

    private fun invocationsOf(call: MatchResult): List<Invocation> {
        if (call.groups.size == 2) return invocationsOf(call.groupValues[1])
        val name = call.groupValues[1].trim()
        return if (name.isEmpty()) emptyList() else listOf(Invocation(name, paramsJson(call.groupValues[2])))
    }

    
    private fun paramsJson(block: String): String {
        if (PARAM.find(block) == null) return "{}"
        return buildJsonObject {
            for (m in PARAM.findAll(block)) {
                val name = m.groupValues[1].trim()
                if (name.isEmpty()) continue
                val raw = m.groupValues[3]
                val isString = m.groupValues[2] != "false"
                put(name, if (isString) JsonPrimitive(raw) else jsonValue(raw))
            }
        }.toString()
    }

    private fun jsonValue(raw: String) = try {
        json.parseToJsonElement(raw)
    } catch (e: Exception) {
        JsonPrimitive(raw)
    }

    
    private fun callId(c: Invocation, index: Int): String =
        "leaked_" + Integer.toHexString((c.name + "\u0000" + c.argsJson).hashCode()) + "_" + index

    private fun invocationsOf(body: String): List<Invocation> {
        val element = try {
            json.parseToJsonElement(body)
        } catch (e: Exception) {
            return emptyList()
        }
        val items = when (element) {
            is JsonArray -> element.toList()
            is JsonObject -> listOf(element)
            else -> return emptyList()
        }
        return items.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val name = (obj["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (name.isEmpty()) return@mapNotNull null
            val args = obj["arguments"] ?: obj["parameters"]
            Invocation(name, when (args) {
                null -> "{}"
                is JsonPrimitive -> (args as JsonPrimitive).contentOrNull ?: "{}"
                else -> args.toString()
            })
        }
    }
}
