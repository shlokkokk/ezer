package com.shlok.ezer.core.engine.safety.gate

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlin.math.abs

/**
 * Parses and inspects multi-touch gesture paths so safety checks can evaluate
 * the start and end coordinates of every finger path as taps or swipes (S1).
 */
object FingerPath {
    private const val NEAR_DIST = 25

    fun all(args: JsonObject): List<List<Pair<Int, Int>>> {
        val paths = args["paths"] as? JsonArray ?: return emptyList()
        return paths.mapNotNull { rawPath ->
            val points = (rawPath as? JsonArray)?.mapNotNull { rawPoint ->
                val pair = rawPoint as? JsonArray ?: return@mapNotNull null
                if (pair.size < 2) return@mapNotNull null
                val x = (pair[0] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
                val y = (pair[1] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
                x to y
            } ?: return@mapNotNull null
            if (points.isEmpty()) null else points
        }
    }

    fun stays(path: List<Pair<Int, Int>>): Boolean {
        if (path.size < 2) return true
        val first = path.first()
        return path.all { near(first, it) }
    }

    fun near(a: Pair<Int, Int>, b: Pair<Int, Int>): Boolean =
        abs(a.first - b.first) <= NEAR_DIST && abs(a.second - b.second) <= NEAR_DIST

    fun args(point: Pair<Int, Int>): JsonObject = buildJsonObject {
        put("x", point.first)
        put("y", point.second)
    }
}
