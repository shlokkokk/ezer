package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.engine.safety.guard.JsSource
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** Scripts that act on a page through `ezer`: `page-script.js` runs the script, `page-reader.js` answers its questions, each in a world of its own. */
object PageScriptProtocol {
    const val WORLD_PREFIX: String = "ezer-script-"
    const val READER_WORLD_PREFIX: String = "ezer-reader-"
    const val SOURCE_URL: String = "ezer-script.js"
    const val PRELUDE_URL: String = "ezer-prelude.js"
    const val MAX_WAIT_MS: Int = 10_000

    /** Lines that stand in front of the script's own first line. */
    const val LINE_OFFSET: Int = 4

    /** Waits for the next call of the script. Null when there will be none. */
    const val TAKE: String = "globalThis.__ezerTake()"
    const val END: String = "globalThis.__ezerEnd && globalThis.__ezerEnd()"

    val ALLOWED_GLOBALS: List<String> get() = PageScripts.BUILT_IN
    val SECRET_INPUT_TYPES: List<String> get() = PageScripts.SECRET_TYPES
    val SECRET_AUTOCOMPLETE: List<String> get() = PageScripts.SECRET_PURPOSES
    const val SECRET_MASK: String = PageScripts.MASK

    val PRELUDE: String by lazy { PageScripts.load("page-script.js", mapOf("SOURCE" to SOURCE_URL, "PRELUDE_SOURCE" to PageScripts.Raw(PRELUDE_URL), "MAX_WAIT" to MAX_WAIT_MS)) }
    val READER: String by lazy { PageScripts.load("page-reader.js", mapOf("PRELUDE_SOURCE" to PageScripts.Raw(PRELUDE_URL))) }

    fun run(code: String): String = "globalThis.__ezerRun(${PageScripts.json(code)})"
    fun settle(id: Int, result: JsonObject): String = "globalThis.__ezerSettle && globalThis.__ezerSettle($id, ${PageScripts.json(result)})"
    fun read(spec: JsonObject): String = "globalThis.__ezerRead(${PageScripts.json(spec)})"

    /** Why a script is not run at all. An import would load code from the network. */
    fun codeProblem(code: String): String? =
        if (JsSource.usesImport(code)) "import is not available in page scripts (write the word only inside strings or comments)" else null

    fun parseCall(text: String): ScriptCall? {
        val o = try { Json.parseToJsonElement(text) as? JsonObject } catch (_: SerializationException) { null } ?: return null
        val id = (o["id"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull?.takeIf { it >= 0 } ?: return null
        val op = (o["op"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        return ScriptCall(id, op, o.obj("args") ?: JsonObject(emptyMap()))
    }

    /** What the script says went wrong, and in which of its own lines. */
    fun error(details: JsonObject): Pair<String, Int?> {
        val whole = details.obj("exception")?.let { it.text("description") ?: it.text("value") } ?: details.text("text") ?: "script failed"
        val line = LINE.find(whole)?.groupValues?.get(1)?.toIntOrNull()?.minus(LINE_OFFSET)?.coerceAtLeast(1)
        return whole.lineSequence().first().trim().take(MESSAGE_MAX) to line
    }

    fun requestFromScript(event: JsonObject): Boolean = PageScripts.calledFrom(event, setOf(SOURCE_URL, PRELUDE_URL))

    /** The page goes elsewhere although no action of the script is under way. */
    fun navigationOutsideAction(event: JsonObject, mainFrame: String?, inAction: Boolean): Boolean = !inAction && mainFrame != null && event.text("frameId") == mainFrame

    private const val MESSAGE_MAX = 1_000
    private val LINE = Regex(Regex.escape(SOURCE_URL) + ":(\\d+)")
}
