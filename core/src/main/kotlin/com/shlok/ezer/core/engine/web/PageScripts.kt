package com.shlok.ezer.core.engine.web

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The JavaScript that Ezer puts into pages. It lies in resource files; names in them like `__THIS__` are filled in here. */
internal object PageScripts {
    /** Fields with these types or purposes are never shown. */
    val SECRET_TYPES: List<String> = listOf("password", "hidden")
    val SECRET_PURPOSES: List<String> = listOf("current-password", "new-password", "cc-number", "cc-csc", "cc-exp", "cc-exp-month", "cc-exp-year")
    const val MASK: String = "***"

    /** What the language itself has and a script may use. Nothing in here leads to the page or the network. */
    val BUILT_IN: List<String> = listOf(
        "undefined", "NaN", "Infinity", "Object", "Array", "Number", "Boolean", "String", "Symbol", "BigInt", "Date", "RegExp", "Promise", "Map", "Set", "WeakMap", "WeakSet",
        "WeakRef", "JSON", "Math", "Intl", "Reflect", "Proxy", "Error", "AggregateError", "EvalError", "RangeError", "ReferenceError", "SyntaxError", "TypeError", "URIError",
        "ArrayBuffer", "DataView", "Int8Array", "Uint8Array", "Uint8ClampedArray", "Int16Array", "Uint16Array", "Int32Array", "Uint32Array", "Float32Array", "Float64Array",
        "BigInt64Array", "BigUint64Array", "parseInt", "parseFloat", "isNaN", "isFinite", "encodeURI", "encodeURIComponent", "decodeURI", "decodeURIComponent", "Iterator",
    )

    fun load(name: String, fill: Map<String, Any?>): String {
        val all = fill + mapOf("MASK" to MASK, "SECRET_TYPES" to SECRET_TYPES, "SECRET_PURPOSES" to SECRET_PURPOSES, "BUILT_IN" to BUILT_IN)
        val parts = mapOf("DOM" to file("dom.js"), "CLOSED" to file("closed.js"), "SELECTORS" to SelectorPolicy.JS)
        // Two rounds, because the parts have names of their own.
        val whole = NAME.replace(file(name)) { parts[it.groupValues[1]] ?: it.value }
        return NAME.replace(whole) { m -> literal(all.getValue(m.groupValues[1])) }
    }

    private fun file(name: String) = checkNotNull(PageScripts::class.java.getResource("/web/$name")) { "missing page script $name" }.readText()

    private fun literal(v: Any?): String = when (v) {
        is Raw -> v.text
        is Map<*, *> -> json(JsonObject(v.entries.associate { (k, x) -> "$k" to array(x as List<*>) }))
        is List<*> -> json(array(v))
        is Number, is Boolean, null -> "$v"
        else -> json(JsonPrimitive("$v"))
    }

    private fun array(v: List<*>) = JsonArray(v.map { JsonPrimitive("$it") })

    /** Put in as it is, without quotes. */
    class Raw(val text: String)

    /** As JavaScript reads it: these two end a line there, but not in JSON. */
    fun json(v: kotlinx.serialization.json.JsonElement): String = Json.encodeToString(v).replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
    fun json(s: String): String = json(JsonPrimitive(s))

    private val NAME = Regex("__([A-Z][A-Z_]*[A-Z])__")

    /** Whether one of these scripts made the browser do something: its name is among those that called. */
    fun calledFrom(event: JsonObject, sources: Set<String>): Boolean {
        var stack = event.obj("initiator")?.obj("stack")
        while (stack != null) {
            if (stack.list("callFrames").any { (it as? JsonObject)?.text("url") in sources }) return true
            stack = stack.obj("parent")
        }
        return false
    }
}
