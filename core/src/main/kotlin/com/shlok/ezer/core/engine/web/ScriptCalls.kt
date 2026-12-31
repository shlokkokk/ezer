package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.run.ManualControl
import com.shlok.ezer.core.tool.SubActions
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * What a page script may do. Each action is run by [sub] like a step the model asks for itself, so the same questions and guards apply. An answer
 * that the script must not talk itself past ends it.
 */
internal class ScriptCalls(private val callId: String, private val sub: SubActions?, private val tools: ToolIndex) : ScriptBridge {
    private val steps = mutableListOf<JsonObject>()
    private val logs = mutableListOf<String>()
    private var lostLogs = 0
    private var ran = 0
    private var actions = 0
    private var navigations = 0
    private var reads = 0

    /** The screen as the script saw it last. Null after an action, because that can change it. */
    private var seen: String? = null
    private var ended: ScriptAbort? = null
    private var endedWith = JsonObject(emptyMap())

    override fun log(text: String) {
        if (logs.size < MAX_LOGS) logs += text.takeWhole(MAX_LOG_CHARS) else lostLogs++
    }

    override suspend fun call(op: String, args: JsonObject): JsonObject {
        ended?.let { throw it }
        return try {
            when (op) {
                "snapshot" -> snapshot()
                "read" -> read(args)
                "query", "queryAll", "text" -> ofPage(op, args)
                "waitText" -> waitText(args)
                "tap" -> onElement(op, args, Verb.Tap) {}
                "type" -> onElement(op, args, Verb.TypeText) {
                    put("text", args.string("text")?.takeIf { it.isNotEmpty() } ?: wrong("ezer.type needs the text to type"))
                    if (args.flag("enter")) put("pressEnter", true)
                }
                "scroll" -> scroll(args)
                "navigate" -> {
                    val url = args.string("url")?.takeIf { it.isNotBlank() } ?: wrong("ezer.navigate needs a full http(s) url")
                    act(op, Verb.Navigate, buildJsonObject { put("url", url) }, mapOf("url" to JsonPrimitive(url)))
                }
                else -> failed("unknown_call", "ezer.$op does not exist")
            }
        } catch (e: Wrong) {
            failed(e.code, e.message.orEmpty())
        }
    }

    private suspend fun snapshot(): JsonObject {
        noteRead()
        val r = run("snapshot", Verb.ListElements, JsonObject(emptyMap()), emptyMap())
        if (!r.worked) return r.failure()
        seen = r.content.text("snapshotId")
        return value(buildJsonObject {
            seen?.let { put("snapshotId", it) }
            for (k in listOf("url", "title")) r.content[k]?.let { put(k, it) }
            putJsonArray("elements") {
                r.content.list("elements").filterIsInstance<JsonObject>().forEach { e -> add(JsonObject(ELEMENT.mapNotNull { k -> e[k]?.let { k to it } }.toMap())) }
            }
            put("truncated", r.content.flag("truncated"))
        })
    }

    private suspend fun read(args: JsonObject): JsonObject {
        val max = args.whole("maxChars", 1, READ_PAGE_MAX_CHARS, "maxChars must be an integer 1-$READ_PAGE_MAX_CHARS") ?: READ_CHARS
        val offset = args.whole("offset", 0, Int.MAX_VALUE, "offset must be a non-negative integer")
        noteRead()
        val r = run("read", Verb.ReadPage, buildJsonObject { put("maxChars", max); offset?.let { put("offset", it) } }, emptyMap())
        if (!r.worked) return r.failure()
        return value(buildJsonObject {
            for (k in listOf("url", "title")) r.content[k]?.let { put(k, it) }
            put("text", unwrapped(r.content.text("text").orEmpty()))
            for (k in listOf("links", "truncated", "nextOffset")) r.content[k]?.let { put(k, it) }
        })
    }

    /** Checked here, answered by the reader in the page. */
    private fun ofPage(op: String, args: JsonObject): JsonObject {
        val selector = args.string("selector")?.takeIf { it.isNotBlank() && it.length <= MAX_SELECTOR } ?: wrong("ezer.$op needs a CSS selector (at most $MAX_SELECTOR characters)")
        if (SelectorPolicy.selectsByValue(selector)) {
            wrong("selecting by the value attribute is not allowed; read values with fields: ['value']", "invalid_selector")
        }
        val fields = fields(args["fields"])
        val limit = args.whole("limit", 1, QUERY_MAX_ITEMS, "limit must be 1-$QUERY_MAX_ITEMS") ?: ITEMS
        val most = if (op == "text") READ_PAGE_MAX_CHARS else FIELD_CHARS_MAX
        val max = args.whole("maxChars", 1, most, "maxChars must be 1-$most") ?: if (op == "text") READ_CHARS else FIELD_CHARS
        noteRead()
        steps += buildJsonObject { put("n", ++ran); put("op", op); put("selector", selector.takeWhole(MAX_SHOWN)); put("ok", true) }
        return buildJsonObject {
            put("ok", true)
            put("read", buildJsonObject {
                put("mode", if (op == "text") "text" else if ("count" in fields) "count" else if (op == "query") "one" else "all")
                put("selector", selector); put("fields", JsonArray(fields.map(::JsonPrimitive))); put("limit", limit); put("maxChars", max)
            })
        }
    }

    private fun fields(given: JsonElement?): List<String> {
        val list = when (given) {
            null, JsonNull -> return listOf("text")
            is JsonArray -> given
            is JsonPrimitive -> listOf(given)
            else -> emptyList()
        }
        return list.map { e -> (e as? JsonPrimitive)?.takeIf { it.isString && it.content in FIELDS }?.content ?: wrong(FIELDS_WORDS) }.distinct().ifEmpty { wrong(FIELDS_WORDS) }
    }

    private suspend fun waitText(args: JsonObject): JsonObject {
        val text = args.string("text")?.takeIf { it.isNotBlank() } ?: wrong("ezer.wait needs {text}")
        val most = PageScriptProtocol.MAX_WAIT_MS
        val ms = args.whole("timeoutMs", 0, most, "timeoutMs must be 0-$most") ?: WAIT_MS
        noteRead()
        // The tool waits half a second at least.
        val seconds = (ms / 1000.0).coerceAtLeast(0.5)
        val r = run("waitText", Verb.WaitFor, buildJsonObject { put("condition", WaitKind.TEXT_PRESENT.wire); put("value", text); put("seconds", seconds) }, emptyMap())
        return if (r.worked) value(JsonPrimitive(r.content.flag("met"))) else r.failure()
    }

    private suspend fun onElement(op: String, args: JsonObject, verb: Verb, more: JsonObjectBuilder.() -> Unit): JsonObject {
        val ref = args.string("ref")?.takeIf { it.isNotBlank() } ?: wrong("ezer.$op needs an element ref from ezer.snapshot(), e.g. \"@e3\"")
        val shot = seen ?: wrong("call ezer.snapshot() first; tap and type use refs from the latest snapshot in this script", "no_snapshot")
        val extra = buildJsonObject(more)
        return act(op, verb, buildJsonObject { put("ref", ref); put("snapshotId", shot); extra.forEach { (k, v) -> put(k, v) } }, mapOf("ref" to JsonPrimitive(ref)))
    }

    private suspend fun scroll(args: JsonObject): JsonObject {
        val way = args.string("direction")?.takeIf { it in WAYS } ?: wrong("ezer.scroll takes 'up', 'down', 'left' or 'right'")
        val amount = args.whole("amount", 1, MAX_SCROLL, "amount must be 1-$MAX_SCROLL")
        return act("scroll", Verb.Scroll, buildJsonObject { put("direction", way); amount?.let { put("amount", it) } }, emptyMap())
    }

    private suspend fun act(op: String, verb: Verb, args: JsonObject, shown: Map<String, JsonElement>): JsonObject {
        if (sub == null) end("actions_unavailable", "page actions cannot be run from a script here")
        if (actions >= SCRIPT_MAX_ACTIONS) end(LIMIT, "the script reached its limit of $SCRIPT_MAX_ACTIONS actions")
        if (verb == Verb.Navigate && navigations >= SCRIPT_MAX_NAVIGATIONS) end(LIMIT, "the script reached its limit of $SCRIPT_MAX_NAVIGATIONS navigations")
        actions++
        if (verb == Verb.Navigate) navigations++
        val r = run(op, verb, args, shown)
        if (r.worked) seen = null
        return if (r.worked) value(result(r)) else r.failure()
    }

    private fun result(r: ToolExecution) = buildJsonObject {
        changed(r)?.let { put("changed", it) }
        for (k in listOf("url", "title", "loaded", "httpStatus", "verification")) r.content[k]?.let { put(k, it) }
    }

    private fun changed(r: ToolExecution): Boolean? = r.changed ?: r.content["changed"]?.let { r.content.flag("changed") }

    private fun noteRead() {
        if (reads >= SCRIPT_MAX_READS) end(LIMIT, "the script reached its limit of $SCRIPT_MAX_READS reads")
        reads++
    }

    /** Steps are counted over everything a script does, so that the model can tell which one is meant. */
    private suspend fun run(op: String, verb: Verb, args: JsonObject, shown: Map<String, JsonElement>): ToolExecution {
        val runner = sub ?: end("actions_unavailable", "page actions cannot be run from a script here")
        val tool = tools.nameOf(verb, WEB) ?: end("actions_unavailable", "page actions cannot be run from a script here")
        val r = runner.run(Part.ToolCall("$callId.${++ran}", tool, args.toString()))
        val error = r.content.text("error")
        val c = r.content
        steps += buildJsonObject {
            put("n", ran); put("op", op)
            shown.forEach { (k, v) -> put(k, v) }
            put("ok", r.worked)
            if (!r.worked) put("error", error ?: "failed")
            changed(r)?.let { put("changed", it) }
            for (k in listOf("executed")) c[k]?.let { put(k, it) }
        }
        if (!r.worked && error in FATAL) {
            val keep = listOf("action", "matched", "ask_first").mapNotNull { k -> c[k]?.let { k to it } }.toMap()
            endedWith = JsonObject(keep)
            end(error!!, "ezer.$op (action $ran) stopped the script: ${c.text("message") ?: error}")
        }
        return r
    }

    private fun ToolExecution.failure() = failed(content.text("error") ?: "failed", content.text("message") ?: "the step was not done")

    private class Wrong(val code: String, message: String) : Exception(message)
    private fun wrong(message: String, code: String = "invalid_arguments"): Nothing = throw Wrong(code, message)

    private fun end(code: String, message: String): Nothing = throw ScriptAbort(code, message).also { ended = it }

    private fun value(v: JsonElement) = buildJsonObject { put("ok", true); put("value", v) }
    private fun failed(code: String, message: String) = buildJsonObject { put("ok", false); put("error", code); put("message", message) }

    private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.whole(name: String, min: Int, max: Int, words: String): Int? {
        val e = this[name]?.takeIf { it !is JsonNull } ?: return null
        val n = (e as? JsonPrimitive)?.doubleOrNull?.takeIf { it % 1.0 == 0.0 && it >= min && it <= max } ?: wrong(words)
        return n.toInt()
    }

    /** What the model gets to read about the whole script. */
    fun content(run: ScriptRun): JsonObject = buildJsonObject {
        val stop = ended
        val failure = if (stop != null) ScriptRun.Failed(stop.error, stop.message.orEmpty(), (run as? ScriptRun.Failed)?.line) else run as? ScriptRun.Failed
        put("ok", failure == null)
        if (failure != null) {
            put("error", failure.error)
            put("message", failure.message.trimEnd('.') + if ("ask_first" in endedWith) "." else advice(failure.error))
            failure.line?.let { put("line", it) }
            endedWith.forEach { (k, v) -> put(k, v) }
            if (failure.error == ASKS_FIRST) put("counts_as_failure", false)
            put("recoverable", true)
        } else if (run is ScriptRun.Done) {
            val whole = run.valueJson ?: "null"
            val shown = whole.takeWhole(EVAL_RESULT_MAX_CHARS)
            put("endedBy", "return"); put("result", shown)
            put("truncated", shown.length < whole.length)
        } else {
            put("endedBy", "navigation")
            put("message", "The page navigated to a new document, which ends the script (its state is gone). Observe the new page, then continue or run another script.")
        }
        put("actions", JsonArray(steps))
        if (logs.isNotEmpty()) put("logs", buildJsonArray { logs.forEach { add(it) } })
        if (lostLogs > 0) put("logsDropped", lostLogs)
    }

    private fun advice(error: String): String = when (error) {
        ASKS_FIRST -> ". That action was not run, and the script stopped. Irreversible actions never run from a script: call request_confirmation, then do that step as a normal tool call."
        LIMIT -> ". Split the work: return what you have and continue with another script."
        "timeout" -> ". Do less per script, or raise timeoutMs (at most $SCRIPT_MAX_TIMEOUT_MS)."
        DEVTOOLS_UNAVAILABLE -> ". Do the steps with web_observe, web_tap and web_type_text instead."
        "script_error" -> ". Fix the script and run it again. The script has no DOM (document, window and the like are undefined): " +
            "read with ezer.query / ezer.queryAll / ezer.text, act with ezer.tap / ezer.type / ezer.scroll / ezer.navigate."
        "blocked_network", "blocked_navigation" -> ". The script stopped: only ezer actions may change the page. Observe before going on."
        else -> "."
    }

    private companion object {
        const val LIMIT = "limit_exceeded"
        const val ASKS_FIRST = "confirmation_required"

        /** After these nothing further may happen on the page. */
        val FATAL = setOf(ManualControl.CHANGED, ASKS_FIRST, "guard_stopped", "handed_over", "tab_crashed", "no_tab_open")
        val ELEMENT = listOf("ref", "role", "name", "center")
        val FIELDS = setOf("text", "attrs", "value", "box", "count")
        const val FIELDS_WORDS = "fields must be a list of 'text', 'attrs', 'value', 'box' or 'count'"
        val WAYS = setOf("up", "down", "left", "right")
        const val MAX_SCROLL = 20
        const val MAX_LOGS = 50
        const val MAX_LOG_CHARS = 500
        const val MAX_SELECTOR = 500
        const val MAX_SHOWN = 120
        const val READ_CHARS = 4_000
        const val FIELD_CHARS = 500
        const val FIELD_CHARS_MAX = 4_000
        const val ITEMS = 50
        const val WAIT_MS = 5_000
    }
}
