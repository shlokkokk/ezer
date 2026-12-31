package com.shlok.ezer.core.safety.gate

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlin.math.abs

/** The points a finger passes in `phone_gesture`, each of 999. */
internal object FingerPath {
    /** How far a finger may move and still tap. */
    private const val TAP_SLOP = 20

    fun all(args: JsonObject): List<List<Pair<Int, Int>>> = (args["paths"] as? JsonArray).orEmpty().mapNotNull { path ->
        (path as? JsonArray)?.mapNotNull { point ->
            fun at(i: Int) = ((point as? JsonArray)?.getOrNull(i) as? JsonPrimitive)?.intOrNull
            at(0)?.let { x -> at(1)?.let { y -> x to y } }
        }?.takeIf { it.isNotEmpty() }
    }

    /** The finger hardly moves, so it is a tap. */
    fun stays(path: List<Pair<Int, Int>>) = path.all { near(it, path.first()) }

    fun near(a: Pair<Int, Int>, b: Pair<Int, Int>) = abs(a.first - b.first) <= TAP_SLOP && abs(a.second - b.second) <= TAP_SLOP

    fun args(p: Pair<Int, Int>) = buildJsonObject { put("x", p.first); put("y", p.second) }
}
