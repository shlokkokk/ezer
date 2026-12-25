package com.shlok.ezer.core.engine.record

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

data class RecordingDifference(val kind: Kind, val what: String) {
    enum class Kind {
        /** A call that may change something outside of the run is missing, new or has other values. */
        Outward,

        /** The same for a call that only reads. */
        Call,
        Result, Order, Steps, End,
    }
}

/**
 * Compares two recordings of the same task, for example from the old and the new engine. Steps are answers of models, a repeated question
 * after an error is not one.
 */
object RecordingCompare {
    private class Call(val name: String, val args: JsonElement?, val outward: Boolean, val result: JsonObject?) {
        val same: Pair<String, JsonElement?> get() = name to args
        override fun toString() = "$name with ${JsonDifference.short(args.toString())}"
    }

    fun differences(old: Recording, new: Recording): List<RecordingDifference> = buildList {
        val was = calls(old)
        val now = calls(new)
        val pairs = pairs(was, now)
        val lost = was.indices.filter { i -> pairs.none { it.first == i } }.toMutableList()
        val added = now.indices.filter { i -> pairs.none { it.second == i } }.toMutableList()
        val moved = lost.mapNotNull { i -> added.firstOrNull { now[it].same == was[i].same }?.let { added -= it; i to it } }
        lost -= moved.map { it.first }.toSet()

        moved.forEach { (i, j) -> add(RecordingDifference(RecordingDifference.Kind.Order, "${was[i]} was call ${i + 1} and is call ${j + 1} now")) }
        // The same tool with other values between the same neighbours is one change, not a missing and a new call.
        for (i in lost.toList()) {
            val j = added.firstOrNull { now[it].name == was[i].name && gap(pairs, i, it) } ?: continue
            lost -= i
            added -= j
            add(RecordingDifference(kind(was[i], now[j]), "Call ${i + 1}: " + JsonDifference.first(was[i].args, now[j].args, was[i].name)))
        }
        lost.forEach { add(RecordingDifference(kind(was[it]), "Call ${it + 1} is missing: ${was[it]}")) }
        added.forEach { add(RecordingDifference(kind(now[it]), "Call ${it + 1} is new: ${now[it]}")) }

        (pairs + moved).sortedBy { it.first }.forEach { (i, j) ->
            JsonDifference.first(was[i].result, now[j].result, "result")?.let { add(RecordingDifference(RecordingDifference.Kind.Result, "Call ${i + 1}, ${was[i].name}: $it")) }
        }
        val before = steps(old)
        val after = steps(new)
        for (model in (before.keys + after.keys).sorted()) {
            val a = before[model] ?: 0
            val b = after[model] ?: 0
            if (a != b) add(RecordingDifference(RecordingDifference.Kind.Steps, "Model \"$model\" took $a steps and takes $b now"))
        }
        JsonDifference.first(end(old), end(new), "end")?.let { add(RecordingDifference(RecordingDifference.Kind.End, it)) }
    }

    private fun kind(vararg calls: Call) = if (calls.any { it.outward }) RecordingDifference.Kind.Outward else RecordingDifference.Kind.Call

    private fun gap(pairs: List<Pair<Int, Int>>, i: Int, j: Int) = pairs.count { it.first < i } == pairs.count { it.second < j }

    private fun calls(r: Recording): List<Call> {
        val answers = r.lines.filter { it.type in setOf(Recording.RESULT, Recording.ERROR, Recording.STOPPED) }.associateBy { it.call }
        return r.lines.filter { it.type == Recording.TOOL }.map { t ->
            val answer = answers[t.call]
            Call(t.str("name").orEmpty(), t["args"], t.bool("changes") == true || answer?.bool("committed") == true,
                answer?.let { a -> JsonObject(a.filterKeys { it != "call" && it != "afterMs" }) })
        }
    }

    private fun steps(r: Recording): Map<String, Int> {
        val answered = r.lines.filter { it.type == Recording.REPLY }.mapNotNull { it.call }.toSet()
        return r.lines.filter { it.type == Recording.REQUEST && it.call in answered }.groupingBy { it.str("model").orEmpty() }.eachCount()
    }

    private fun end(r: Recording): JsonObject? = r.lines.lastOrNull { it.type == Recording.END }?.let { JsonObject(it - "type") }

    /** The longest row of equal calls that both have in the same order, as pairs of positions. */
    private fun pairs(a: List<Call>, b: List<Call>): List<Pair<Int, Int>> {
        val best = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
            best[i][j] = if (a[i].same == b[j].same) best[i + 1][j + 1] + 1 else maxOf(best[i + 1][j], best[i][j + 1])
        }
        val out = ArrayList<Pair<Int, Int>>()
        var i = 0
        var j = 0
        while (i < a.size && j < b.size) when {
            a[i].same == b[j].same -> { out += i to j; i++; j++ }
            best[i + 1][j] >= best[i][j + 1] -> i++
            else -> j++
        }
        return out
    }
}
