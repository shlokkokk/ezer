package com.shlok.ezer.core.engine.safety.guard

import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

val DIAGNOSTIC_VERBS: Set<Verb> = setOf(
    Verb.Observe, Verb.ListElements, Verb.Screenshot, Verb.Describe, Verb.Diagnose, Verb.FindVisually,
)

val PAGE_READ_VERBS: Set<Verb> = setOf(
    Verb.ReadPage, Verb.Query, Verb.Collect, Verb.PhoneFind, Verb.PhoneExtract, Verb.PhoneDialog,
)

private val STRIP_KEYS = setOf("snapshotId", "guard", "advice")

fun resultFingerprint(content: JsonObject): Long = fnv1a(canonical(content, stripTop = true))

fun elementsHash(elements: JsonArray): Long? {
    if (elements.isEmpty()) return null
    return fnv1a(canonicalElement(elements, stripRef = true))
}

private fun canonical(obj: JsonObject, stripTop: Boolean): String {
    val entries = obj.entries
        .filter { !stripTop || it.key !in STRIP_KEYS }
        .sortedBy { it.key }
    return entries.joinToString(",", "{", "}") { (k, v) -> "$k:${canonicalElement(v, stripRef = false)}" }
}

private fun canonicalElement(el: JsonElement, stripRef: Boolean): String = when (el) {
    is JsonObject -> el.entries
        .filter { !stripRef || it.key != "ref" }
        .sortedBy { it.key }
        .joinToString(",", "{", "}") { (k, v) -> "$k:${canonicalElement(v, stripRef)}" }
    is JsonArray -> el.joinToString(",", "[", "]") { canonicalElement(it, stripRef) }
    is JsonPrimitive -> el.toString()
}

private fun fnv1a(s: String): Long {
    var h = -3750763034362895579L // 0xcbf29ce484222325
    for (ch in s) {
        h = h xor ch.code.toLong()
        h *= 1099511628211L // 0x100000001b3
    }
    return h
}
