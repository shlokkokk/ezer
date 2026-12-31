package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.str
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Some cheap services write a tool call into the text instead of using the field for it. This takes such calls out of a growing text.
 * Only tools in [offered] count, null means any name, and nothing inside code: a page that the model quotes must not act. All the rest goes
 * to [visible].
 * Every letter is looked at once, except for the few of a mark that is not complete yet.
 */
internal class WrittenCalls(private val offered: Set<String>?, private val visible: (String) -> Unit) {
    class Call(val name: String, val argsJson: String)

    val calls = ArrayList<Call>()
    private val raw = StringBuilder()
    /** Everything before is decided. */
    private var at = 0
    private var ended = false
    private val code = CodeMarks(raw)
    private val searched = HashMap<Regex, Int>()
    private var afterCall = false

    fun add(piece: String) {
        raw.append(piece)
        scan()
    }

    fun end() {
        ended = true
        scan()
    }

    private fun scan() {
        val out = StringBuilder()
        while (at < raw.length) {
            val next = code.advance(at, ended) ?: break
            if (next > at) {
                show(next, out)
            } else if (!step(out)) break
        }
        if (out.isNotEmpty()) visible(out.toString())
    }

    /** What to do at a '<' outside of code. False means that more text is needed. */
    private fun step(out: StringBuilder): Boolean {
        val edge = minOf(raw.length, at + MAX_MARK)
        val mark = OPEN.toPattern().matcher(raw).region(at, edge)
        if (!mark.lookingAt()) {
            if (mark.hitEnd() && edge == raw.length && !ended) return false
            return true.also { show(at + 1, out) }
        }
        val start = mark.end()
        return when {
            mark.group(1) != null -> block(start, CALL_END, out, { it == '{' || it == '[' }) { jsonCalls(it) }
            mark.group(2) != null -> block(start, INVOKE_END, out, { true }) { body -> parameters(mark.group(2), body)?.let(::listOf) }
            else -> wrapper(start, mark.group(3) != null, out)
        }
    }

    private fun block(start: Int, end: Regex, out: StringBuilder, fits: (Char) -> Boolean, read: (String) -> List<Call>?): Boolean {
        val first = (start until minOf(raw.length, start + MAX_MARK)).firstOrNull { !raw[it].isWhitespace() }
        if (first == null && raw.length < start + MAX_MARK && !ended) return false
        if (first == null || !fits(raw[first])) return true.also { show(start, out) }
        val close = end.find(raw, maxOf(start, searched[end] ?: 0))
        if (close == null) {
            // The next search does not start over. After the last piece there is no end for any other mark either.
            searched[end] = maxOf(start, raw.length - if (ended) 0 else MAX_MARK)
            return ended.also { if (it) show(start, out) }
        }
        val found = read(raw.substring(start, close.range.first))
        if (found == null) {
            show(close.range.last + 1, out)
        } else {
            calls += found
            afterCall = true
            // The words around a call stay apart.
            if (at > 0) out.append(' ')
            hide(close.range.last + 1)
        }
        return true
    }

    /** The marks around a group of calls. They only disappear together with a call. */
    private fun wrapper(start: Int, closing: Boolean, out: StringBuilder): Boolean {
        val next = (start until minOf(raw.length, start + MAX_MARK)).firstOrNull { !raw[it].isWhitespace() }
        if (!closing && next == null && !ended) return false
        if (if (closing) afterCall else next != null && raw[next] == '<') hide(start) else show(start, out)
        return true
    }

    private fun show(to: Int, out: StringBuilder) {
        if (afterCall && (at until to).any { !raw[it].isWhitespace() }) afterCall = false
        out.append(raw, at, to)
        code.passed(at, to)
        at = to
    }

    private fun hide(to: Int) {
        code.jumped()
        at = to
    }

    private fun fits(name: String) = name.isNotEmpty() && (offered == null || name in offered)

    private fun jsonCalls(body: String): List<Call>? {
        val root = parse(body)?.takeIf { it.isSound() } ?: return null
        return (root as? JsonArray ?: listOf(root)).map { jsonCall(it) ?: return null }.ifEmpty { null }
    }

    private fun jsonCall(from: JsonElement): Call? {
        val call = from as? JsonObject ?: return null
        val name = call.str("name")?.takeIf(::fits) ?: return null
        val arguments = when (val given = call["arguments"]) {
            null, JsonNull -> "{}"
            is JsonObject -> given.toString()
            is JsonPrimitive -> given.content.ifBlank { "{}" }.takeIf { soundObject(it) != null } ?: return null
            is JsonArray -> return null
        }
        return Call(name, arguments)
    }

    /** A value is text unless the mark says something else. */
    private fun parameters(name: String, body: String): Call? {
        if (!fits(name)) return null
        val values = LinkedHashMap<String, JsonElement>()
        var from = 0
        while (true) {
            val open = PARAMETER.find(body, from) ?: break
            val close = PARAMETER_END.find(body, open.range.last + 1) ?: break
            val (key, kind) = open.destructured
            val value = body.substring(open.range.last + 1, close.range.first)
            from = close.range.last + 1
            values[key] = parse(value).takeIf { kind == "false" && it?.isSound() == true } ?: JsonPrimitive(value)
        }
        return Call(name, JsonObject(values).toString())
    }

    private fun parse(text: String): JsonElement? = try {
        Json.parseToJsonElement(text)
    } catch (e: SerializationException) {
        null
    } catch (e: StackOverflowError) {
        null
    }

    private companion object {
        const val MAX_MARK = 160
        const val BAR = "[|\uFF5C]"
        const val DSML = "$BAR{1,2}DSML$BAR{1,2}"
        val OPEN = Regex("<(?:$BAR{0,2}(tool_call)$BAR{0,2}>|$DSML(?:invoke)\\s+name=\"([^\"<>]{1,80})\"\\s*>|(/)?$DSML(?:function_calls|tool_calls)>)")
        val CALL_END = Regex("</$BAR{0,2}tool_call$BAR{0,2}>")
        val INVOKE_END = Regex("</$DSML(?:invoke)>")
        val PARAMETER = Regex("<$DSML(?:parameter)\\s+name=\"([^\"]*)\"(?:\\s+string=\"([^\"]*)\")?\\s*>")
        val PARAMETER_END = Regex("</$DSML(?:parameter)>")
    }
}
