package com.shlok.ezer.core.engine.screen.map

import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What an action on a screen led to. Saved by name. */
@Serializable
enum class TransitionEffect { NAVIGATED, STATE_CHANGED, NONE, LEFT_APP, UNKNOWN }

/** [action]: the tool. [target]: what it was done to. [to]: the screen that followed, null outside the app. [offTrack]: how often it led elsewhere. */
@Serializable
data class Transition(val action: String, val target: String?, val effect: TransitionEffect, val to: String?, val count: Int = 1, val offTrack: Int = 0) {
    fun key(): String = listOf(action, target.orEmpty(), effect.name, to.orEmpty()).joinToString(ScreenId.BETWEEN)
}

/** A screen of an app. [anchors]: the texts it is known by, and how often each was seen. [status]: provisional until it was seen twice. */
@Serializable
data class ScreenNode(
    val id: String, val app: String, val name: String = "", val anchors: Map<String, Int> = emptyMap(), val levels: Map<String, Int> = emptyMap(),
    val transitions: Map<String, Transition> = emptyMap(), val visits: Int = 1, val status: String = PROVISIONAL,
) {
    companion object {
        const val PROVISIONAL: String = "provisional"
        const val CONFIRMED: String = "confirmed"
    }
}

object ScreenId {
    internal const val BETWEEN = "\u0000"
    private const val BYTES = 8

    fun of(app: String, signature: String): String =
        MessageDigest.getInstance("SHA-256").digest((app + BETWEEN + signature).toByteArray()).take(BYTES).joinToString("") { "%02x".format(it) }

    /** The same for the same texts in any order. */
    fun signature(texts: List<String>): String = texts.distinct().sorted().joinToString(BETWEEN)
}

/** The screens of [app] and the ways between them. */
@Serializable
data class ScreenGraph(val app: String, val nodes: Map<String, ScreenNode>) {
    fun nodes(): List<ScreenNode> = nodes.values.toList()

    /** The shortest way, or null. */
    fun path(from: String, to: String): List<Transition>? {
        if (from == to) return emptyList()
        if (from !in nodes) return null
        val ways = hashMapOf(from to emptyList<Transition>())
        val next = ArrayDeque(listOf(from))
        while (next.isNotEmpty()) {
            val here = next.removeFirst()
            if (here == to) return ways.getValue(here)
            for (t in nodes.getValue(here).transitions.values) {
                val there = t.to ?: continue
                if (there in ways || there !in nodes) continue
                ways[there] = ways.getValue(here) + t
                next += there
            }
        }
        return null
    }

    /** With what [fragment] saw on top. Nothing changes when it is of another app. */
    fun mergedWith(fragment: ScreenGraph): ScreenGraph = if (fragment.app != app) this else copy(nodes = both(nodes, fragment.nodes, ::merge))

    private fun merge(a: ScreenNode, b: ScreenNode) = a.copy(
        name = a.name.ifEmpty { b.name }, anchors = both(a.anchors, b.anchors, Int::plus), levels = both(a.levels, b.levels, Int::plus),
        transitions = both(a.transitions, b.transitions) { x, y -> x.copy(count = x.count + y.count, offTrack = x.offTrack + y.offTrack) },
        visits = a.visits + b.visits, status = ScreenNode.CONFIRMED,
    )

    private fun <V> both(a: Map<String, V>, b: Map<String, V>, one: (V, V) -> V): Map<String, V> = LinkedHashMap(a).also { all -> b.forEach { (k, v) -> all[k] = all[k]?.let { one(it, v) } ?: v } }

    companion object {
        /** How many steps two ways have in common from the start. */
        fun commonPrefix(a: List<Transition>, b: List<Transition>): Int = a.zip(b).takeWhile { (x, y) -> x == y }.size
    }
}

/** The form in which a map is saved. */
object ScreenGraphCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(graph: ScreenGraph): String = json.encodeToString(ScreenGraph.serializer(), graph)

    fun decode(text: String): ScreenGraph = json.decodeFromString(ScreenGraph.serializer(), text)
}

interface ScreenMapStore {
    fun load(app: String): ScreenGraph?

    fun save(app: String, graph: ScreenGraph)

    fun apps(): List<String>
}

object ScreenMapGrower {
    /** Adds what a task saw to what is known. */
    fun grow(store: ScreenMapStore, fragments: Map<String, ScreenGraph>) {
        for ((app, seen) in fragments) if (seen.nodes.isNotEmpty()) store.save(app, store.load(app)?.mergedWith(seen) ?: seen)
    }
}
