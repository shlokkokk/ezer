package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.tool.Verb

/**
 * Tracks repeated collection reads with no new content using FNV-1a 64-bit hashing.
 * Fresh observations reset stale count for any verb; stale increments only for COLLECTION_VERBS.
 */
class NewDataTracker(private val limit: Int = LIMIT) {
    private val seen = HashSet<Long>()
    var stale: Int = 0
        private set

    val exhausted: Boolean get() = stale >= limit

    fun reset() {
        seen.clear()
        stale = 0
    }

    /**
     * Records a read observation.
     * Returns true if the observation was fresh (new hash), false if duplicate.
     */
    fun after(verb: Verb?, kindWire: String, placeKindWire: String, placeName: String, text: String): Boolean {
        val h = hash(kindWire, placeKindWire, placeName, text)
        val fresh = seen.add(h)
        if (fresh) {
            stale = 0
        } else if (verb != null && verb in COLLECTION_VERBS) {
            stale++
        }
        return fresh
    }

    /**
     * Records multiple observations for one tool execution.
     * If any observation is fresh, resets stale to 0; otherwise increments stale once if verb is a collection verb.
     */
    fun afterBatch(verb: Verb?, observations: List<Item>): Boolean {
        if (observations.isEmpty()) return false
        var anyFresh = false
        for (obs in observations) {
            if (seen.add(hash(obs.kindWire, obs.placeKindWire, obs.placeName, obs.text))) {
                anyFresh = true
            }
        }
        if (anyFresh) {
            stale = 0
        } else if (verb != null && verb in COLLECTION_VERBS) {
            stale++
        }
        return anyFresh
    }

    data class Item(
        val kindWire: String,
        val placeKindWire: String,
        val placeName: String,
        val text: String,
    )

    companion object {
        const val LIMIT = 5

        val COLLECTION_VERBS: Set<Verb> = setOf(
            Verb.Observe,
            Verb.ListElements,
            Verb.Query,
            Verb.Collect,
            Verb.PhoneExtract,
            Verb.ReadPage,
            Verb.EvaluateJs,
            Verb.SiteCommand,
        )

        private const val FNV_OFFSET = -3750763034362895579L // 0xcbf29ce484222325uL
        private const val FNV_PRIME = 1099511628211L        // 0x100000001b3uL

        fun hash(kindWire: String, placeKindWire: String, placeName: String, text: String): Long =
            fnv1a64("$kindWire\u0000$placeKindWire\u0000$placeName\u0000$text")

        fun fnv1a64(input: String): Long {
            var h = FNV_OFFSET
            val bytes = input.toByteArray(Charsets.UTF_8)
            for (b in bytes) {
                h = h xor (b.toLong() and 0xFFL)
                h *= FNV_PRIME
            }
            return h
        }
    }
}
