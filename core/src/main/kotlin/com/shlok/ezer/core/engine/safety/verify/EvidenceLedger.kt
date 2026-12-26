package com.shlok.ezer.core.engine.safety.verify

import com.shlok.ezer.core.engine.safety.gate.SecretText
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation

/**
 * Bounded per-task ledger of observations actually read by the agent (section 4.8).
 *
 * Keeps up to [capChars] characters (oldest dropped first, never the last entry),
 * deduplicates identical text at the same place, strips secrets via [SecretText],
 * and ignores text Ezer typed itself or entries produced during user handover.
 */
class EvidenceLedger(private val capChars: Int = STORE_CHARS) {
    private val entries = mutableListOf<Observation>()
    private val typed = mutableSetOf<String>()
    private val secrets = SecretText()
    private var totalChars = 0
    private var nextId = 1
    private var afterTakeover = false

    val all: List<Observation> get() = entries.toList()
    val isEmpty: Boolean get() = entries.isEmpty()
    val lastId: Int get() = entries.lastOrNull()?.id ?: 0

    fun add(o: Observation, step: Int = o.step, atMs: Long = o.atMs): Observation? {
        if (afterTakeover && o.kind == ObsKind.Read && o.inputs != null) {
            afterTakeover = false
            return null
        }
        val cleanText = withoutEcho(clip(o.kind, secrets.hide(o.text)))
        if (cleanText.isBlank()) return null

        val normalized = norm(cleanText)
        val existingIdx = entries.indexOfFirst { it.place == o.place && norm(it.text) == normalized }
        if (existingIdx >= 0) {
            val prev = entries.removeAt(existingIdx)
            totalChars -= prev.text.length
        }
        val stored = o.copy(id = nextId++, text = cleanText, step = step, atMs = atMs)
        entries.add(stored)
        totalChars += stored.text.length
        while (totalChars > capChars && entries.size > 1) {
            val removed = entries.removeAt(0)
            totalChars -= removed.text.length
        }
        return stored
    }

    fun restore(o: Observation): Observation {
        val id = if (o.id > 0) o.id else nextId++
        if (id >= nextId) nextId = id + 1
        val stored = o.copy(id = id)
        entries.add(stored)
        totalChars += stored.text.length
        return stored
    }

    fun has(kind: ObsKind, text: String): Boolean {
        val n = norm(text)
        return entries.any { it.kind == kind && norm(it.text) == n }
    }

    fun noteTyped(text: String) {
        val t = text.trim()
        if (t.length >= 4) typed.add(norm(t))
    }

    fun noteTakeover() {
        afterTakeover = true
    }

    fun copy(): EvidenceLedger {
        val c = EvidenceLedger(capChars)
        c.entries.addAll(entries)
        c.typed.addAll(typed)
        c.totalChars = totalChars
        c.nextId = nextId
        c.afterTakeover = afterTakeover
        return c
    }

    fun readSince(id: Int): Boolean = entries.any { it.id > id }

    fun forAnswer(goal: String, answer: String): List<Observation> {
        if (entries.isEmpty()) return emptyList()
        val chosen = LinkedHashMap<Int, Observation>()
        // 1. Entries matching claims in the answer.
        for (e in entries) {
            if (Grounding.hitLines(e.text, goal, answer).isNotEmpty()) {
                chosen[e.id] = e
            }
        }
        // 2. Newest read of each place named in the goal or answer.
        val hay = (goal + " " + answer).lowercase()
        for (e in entries.asReversed()) {
            val place = e.where ?: continue
            val names = placeNames(place)
            if (names.any { hay.contains(it) } && chosen.values.none { it.where == place }) {
                chosen[e.id] = e
            }
        }
        // 3. Always include the most recent entry.
        entries.lastOrNull()?.let { chosen[it.id] = it }
        return chosen.values.sortedBy { it.id }
    }

    fun supporting(goal: String, answer: String): List<Observation> {
        if (entries.isEmpty()) return emptyList()
        val hits = entries.filter { Grounding.hitLines(it.text, goal, answer).isNotEmpty() }
        return hits.ifEmpty { listOfNotNull(entries.lastOrNull()) }
    }

    private fun withoutEcho(text: String): String {
        if (typed.isEmpty()) return text
        val lines = text.lines()
        val filtered = lines.filterNot { line ->
            val n = norm(line)
            n.length >= 4 && n in typed
        }
        return if (filtered.size == lines.size) text else filtered.joinToString("\n")
    }

    companion object {
        const val STORE_CHARS: Int = 400_000
        const val EXCERPT_CHARS: Int = 6_000
        const val EXCERPT_CONTEXT: Int = 2
        const val HEAD_CHARS: Int = 1_000
        const val MIN_EXCERPT: Int = 200
        const val RECENT: Int = 3
        const val READ_CHARS: Int = 6_000
        const val OUTPUT_CHARS: Int = 4_000

        private val WS = Regex("\\s+")
        private val PLACE_SPLIT = Regex("[/:.?&=_-]+")
        private val PLACE_NOISE = setOf("com", "org", "net", "www", "http", "https", "app", "android")

        fun excerpt(
            text: String,
            hitLines: Set<Int>,
            maxChars: Int = EXCERPT_CHARS,
            context: Int = EXCERPT_CONTEXT,
            includeHead: Boolean = true,
        ): String {
            if (text.length <= maxChars) return text
            if (hitLines.isEmpty()) return text.take(maxChars) + "…"
            val lines = text.lines()
            val keep = sortedSetOf<Int>()
            for (h in hitLines) {
                for (i in (h - context).coerceAtLeast(0)..(h + context).coerceAtMost(lines.lastIndex)) {
                    keep.add(i)
                }
            }
            val sb = StringBuilder()
            if (includeHead && 0 !in keep) {
                sb.append(lines.first().take(HEAD_CHARS))
                sb.append("\n…\n")
            }
            var prev = -2
            for (idx in keep) {
                if (prev >= 0 && idx > prev + 1) sb.append("…\n")
                sb.append(lines[idx]).append('\n')
                prev = idx
                if (sb.length >= maxChars) break
            }
            return sb.toString().trim().take(maxChars)
        }

        private fun norm(s: String): String = WS.replace(s.trim().lowercase(), " ")

        private fun clip(kind: ObsKind, text: String): String {
            val limit = if (kind == ObsKind.Output || kind == ObsKind.Fact) OUTPUT_CHARS else READ_CHARS
            if (text.length <= limit) return text
            val head = (limit * 3) / 4
            val tail = limit - head
            return text.take(head) + "\n…\n" + text.takeLast(tail)
        }

        private fun placeNames(place: String): List<String> =
            PLACE_SPLIT.split(place.lowercase()).filter { it.length >= 3 && it !in PLACE_NOISE }
    }
}
