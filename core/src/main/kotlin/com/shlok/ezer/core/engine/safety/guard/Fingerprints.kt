package com.shlok.ezer.core.engine.safety.guard

import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.abs
import kotlin.math.floor

/** Looking again. Without anything new they count as going in circles. */
internal val DIAGNOSTIC_VERBS = setOf(Verb.Observe, Verb.ListElements, Verb.Screenshot, Verb.Describe, Verb.Diagnose, Verb.ViewPastScreens)
internal val PAGE_READ_VERBS = DIAGNOSTIC_VERBS + setOf(Verb.ReadPage, Verb.EvaluateJs, Verb.SiteCommand)

/** A result without what differs each time. */
internal fun resultFingerprint(content: JsonObject): Long = hash(JsonObject(content.filterKeys { it !in setOf("snapshotId", "guard", "advice") }))

/** Elements without their numbers, which each look gives anew. */
internal fun elementsHash(elements: JsonArray?): Long? = elements?.let { list -> hash(JsonArray(list.map { e -> if (e is JsonObject) JsonObject(e - "ref") else e })) }

/** FNV-1a over 64 bits. */
private fun hash(e: JsonElement): Long = e.toString().toByteArray().fold(-0x340d631b7bdddcdbL) { h, b -> (h xor (b.toLong() and 0xff)) * 0x100000001b3L }

private const val NEAR = 50
private val SWIPE = listOf("startX", "startY", "endX", "endY")

/** The same for steps that try the same: nearly the same spot, or a swipe in the same direction. The reason given for a step does not count. */
fun actionSignature(tool: String, args: JsonObject): String {
    fun number(name: String) = (args[name] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
    val said = LinkedHashMap<String, JsonElement>(args - "reason")
    val spot = listOf("x", "y").associateWith(::number)
    if (null !in spot.values) spot.forEach { (name, at) -> said[name] = JsonPrimitive(floor(at!! / NEAR).toLong()) }
    val swipe = SWIPE.mapNotNull(::number)
    if (swipe.size == SWIPE.size) {
        val (dx, dy) = swipe[2] - swipe[0] to swipe[3] - swipe[1]
        val (axis, far) = if (abs(dy) >= abs(dx)) "V" to dy else "H" to dx
        said -= SWIPE.toSet()
        said["swipeDirection"] = JsonPrimitive(axis + if (far < 0) "-" else "+")
    }
    return "$tool|${sorted(JsonObject(said))}"
}

private fun sorted(e: JsonElement): String = when (e) {
    is JsonObject -> e.toSortedMap().entries.joinToString(",", "{", "}") { (name, value) -> "${JsonPrimitive(name)}:${sorted(value)}" }
    is JsonArray -> e.joinToString(",", "[", "]", transform = ::sorted)
    is JsonPrimitive -> e.toString()
}
