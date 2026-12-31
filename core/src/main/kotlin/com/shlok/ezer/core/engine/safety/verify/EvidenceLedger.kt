package com.shlok.ezer.core.engine.safety.verify

import com.shlok.ezer.core.engine.model.takeLastWhole
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.screen.observation.InputHints
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation

/**
 * Everything a task has read, the newest last. What the model wrote itself is no evidence: it is left out, or an answer could prove itself.
 */
class EvidenceLedger(private val capChars: Int = STORE_CHARS) {
    private val entries = ArrayList<Observation>()
    private var size = 0

    /** Texts the task typed, without spaces. */
    private val typed = LinkedHashSet<String>()
    private var ownerTyped = false

    var lastId = 0
        private set
    val all: List<Observation> get() = entries.toList()
    val isEmpty: Boolean get() = entries.isEmpty()

    /** Null when nothing is left of it. */
    fun add(o: Observation, step: Int = o.step, atMs: Long = o.atMs): Observation? {
        val fields = o.inputs?.names?.map(::bare)?.filter(String::isNotEmpty)
        val written = o.authored?.let(::bare).orEmpty()
        val lines = Redactor.text(o.text).lines().filterNot { line ->
            val bare = bare(line)
            // After the owner had the phone, what stands in a field is theirs. It could be a password.
            val private = ownerTyped && fields != null && bare in fields && typed.none { it in bare }
            private || bare.isNotEmpty() && written.isNotEmpty() && bare in written
        }
        val text = clip(o.kind, lines.joinToString("\n")).ifBlank { return null }
        return keep(o.copy(
            text = text, place = o.place?.run { copy(name = Redactor.text(name)) }, title = o.title?.let(Redactor::text)?.ifBlank { null }, authored = null,
            inputs = fields?.let { InputHints(it, o.inputs?.focused?.let(::bare)?.ifEmpty { null }) }, step = step, atMs = atMs, id = ++lastId,
        ))
    }

    /** One that was kept before, as it is. */
    fun restore(o: Observation): Observation {
        lastId = maxOf(lastId, o.id)
        return keep(o)
    }

    /** The same text of the same place is held once, in its latest place. The oldest go when there is no room. */
    private fun keep(o: Observation): Observation {
        val before = entries.indexOfFirst { it.text == o.text && it.place == o.place }
        if (before >= 0) drop(before)
        entries += o
        size += o.text.length
        while (size > capChars && entries.size > 1) drop(0)
        return o
    }

    private fun drop(index: Int) { size -= entries.removeAt(index).text.length }

    fun has(kind: ObsKind, text: String): Boolean {
        val stored = clip(kind, Redactor.text(text))
        return entries.any { it.text == stored }
    }

    fun noteTyped(text: String) { bare(text).ifEmpty { null }?.let(typed::add) }

    fun noteTakeover() { ownerTyped = true }

    fun readSince(id: Int): Boolean = entries.any { it.id > id && it.kind != ObsKind.Fact }

    fun copy(): EvidenceLedger = EvidenceLedger(capChars).also {
        it.entries += entries
        it.typed += typed
        it.size = size
        it.lastId = lastId
        it.ownerTyped = ownerTyped
    }

    /** Entries that hold a part of the answer. */
    fun supporting(goal: String, answer: String): List<Observation> = entries.mapNotNull(::withoutTyped).filter { holds(goal, answer, it) }

    /** What the verifier gets to see: what holds the answer, the latest state of the places it is about, and what was read last. */
    fun forAnswer(goal: String, answer: String): List<Observation> {
        val open = entries.mapNotNull(::withoutTyped)
        val said = "$goal\n$answer".lowercase()
        val holding = open.filter { holds(goal, answer, it) }
        val places = holding.mapNotNullTo(HashSet()) { it.where } + open.mapNotNull { it.where }.filter { where -> names(where).any { it in said } }
        val latest = open.filter { it.where != null }.associateBy { it.where }.filterKeys { it in places }.values
        val chosen = holding + latest + open.takeLast(1)
        return open.filter { o -> chosen.any { it === o } }
    }

    private fun holds(goal: String, answer: String, o: Observation): Boolean = Grounding.check(goal, answer, listOf(o.text)).let { it.unmatched.size < it.claims.size }

    /** A screen also shows what the task typed into it, and the suggestions for that. Every field accounts for one line. */
    private fun withoutTyped(o: Observation): Observation? {
        if (typed.isEmpty() || o.kind != ObsKind.Read) return o
        val lines = o.text.lines()
        val names = o.inputs?.names
        val filled = names.orEmpty().filter { name -> typed.any { it in name } }.toMutableList()
        val begun = o.inputs?.focused?.let { field -> typed.filter { it in field } }.orEmpty()
        fun own(line: String) = if (names == null) line in typed else filled.remove(line) || line !in names && begun.any { line.length > it.length && line.startsWith(it) }
        val kept = lines.filterNot { own(bare(it)) }
        return if (kept.size == lines.size) o else kept.joinToString("\n").ifBlank { null }?.let { o.copy(text = it) }
    }

    companion object {
        const val STORE_CHARS = 400_000
        const val EXCERPT_CHARS = 6_000
        const val EXCERPT_CONTEXT = 2
        const val MIN_EXCERPT = 300
        const val HEAD_CHARS = 600
        const val READ_CHARS = 6_000
        const val OUTPUT_CHARS = 4_000

        private val SPACES = Regex("\\s+")
        private val BETWEEN_NAMES = Regex("[^\\p{L}\\p{N}]+")
        private val NO_NAMES = setOf("com", "net", "org", "www", "http", "https", "android", "app", "html")

        private fun bare(s: String) = s.replace(SPACES, "")

        /** What people call a place: "shop.example.com" is "shop" and "example". */
        private fun names(where: String) = where.lowercase().split(BETWEEN_NAMES).filter { it.length > 2 && it !in NO_NAMES }

        /**
         * The lines around the [hits] and how many were left out between them, in at most [cap] characters of text. Without hits, or
         * [withHead], the beginning as well.
         */
        fun excerpt(text: String, hits: Set<Int>, context: Int, cap: Int = Int.MAX_VALUE, withHead: Boolean = false): String {
            val lines = text.lines()
            val shown = hits.flatMapTo(HashSet()) { it - context..it + context }
            if (hits.isEmpty() || withHead) {
                var length = 0
                var i = 0
                while (i < lines.size && length < HEAD_CHARS) { shown += i; length += lines[i++].length + 1 }
            }
            var room = cap
            var hidden = 0
            val out = ArrayList<String>()
            fun gap() { if (hidden > 0) out += "[$hidden lines omitted]"; hidden = 0 }
            lines.forEachIndexed { i, line ->
                if (i !in shown || room <= 0) { hidden++; return@forEachIndexed }
                gap()
                out += if (line.length <= room) line else line.take(room) + "[rest of line omitted, ${line.length - room} chars]"
                room -= line.length + 1
            }
            gap()
            return out.joinToString("\n").trimEnd()
        }

        /** Of what a command printed, the end matters as much as the beginning. */
        private fun clip(kind: ObsKind, text: String): String = when (kind) {
            ObsKind.Output, ObsKind.Fact -> if (text.length <= OUTPUT_CHARS) text else
                text.takeWhole(OUTPUT_CHARS / 4 * 3) + "\n…(middle omitted)…\n" + text.takeLastWhole(OUTPUT_CHARS / 4)
            ObsKind.Read, ObsKind.Reply, ObsKind.UserSaid, ObsKind.Attachment -> text.takeWhole(READ_CHARS)
        }
    }
}
