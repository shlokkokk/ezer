package com.shlok.ezer.core.engine.frontdesk

import com.shlok.ezer.core.engine.agent.talk.DeskTurn
import java.security.MessageDigest
import java.util.Base64

/** Tells another assistant what is new in a conversation since it last looked. It holds a [Cursor] and gives it back the next time. */
object DeskFeed {
    /**
     * What was read so far. [turns]: how many turns. [recent]: the fingerprints of the latest of them, because those can still change;
     * [prefix]: one fingerprint of all before those. [part]: a text was too long for one answer and was read up to there.
     */
    data class Cursor(
        val turns: Int, val tasks: Map<String, Seen> = emptyMap(), val prefix: String? = null, val recent: List<String> = emptyList(), val part: Part? = null,
    ) {
        data class Seen(val steps: Int, val state: String)

        /** The first [length] letters were read. [hash] tells whether they are still the same. */
        data class Part(val length: Int, val hash: String)

        /** "part|turns,prefix,recent...;task=steps:state;..." in Base64 */
        fun encode(): String {
            val read = part?.let { "${it.length}.${it.hash}|" }.orEmpty()
            val history = (listOf("$turns") + if (prefix == null) emptyList() else listOf(prefix) + recent).joinToString(",")
            val states = tasks.map { (id, seen) -> ";$id=${seen.steps}:${seen.state}" }.joinToString("")
            return BASE64.encodeToString((read + history + states).toByteArray())
        }

        companion object {
            private val PART = Regex("^(\\d+)\\.([\\w-]+)\\|")
            private val STATE = Regex("[\\w.-]+")

            /** Null for anything this did not write. Everything is told again then. */
            fun decode(text: String?): Cursor? = runCatching {
                val all = String(Base64.getUrlDecoder().decode(text!!.trim()))
                val part = PART.find(all)
                val fields = all.substring(part?.value?.length ?: 0).split(';')
                val history = fields.first().split(',')
                val turns = history.first().toInt()
                val recent = history.drop(2)
                require(turns >= 0 && recent.size <= minOf(turns, RECENT))
                Cursor(
                    turns, fields.drop(1).associate(::seen), history.getOrNull(1), recent,
                    part?.let { Part(it.groupValues[1].toInt(), it.groupValues[2]) },
                )
            }.getOrNull()

            private fun seen(field: String): Pair<String, Seen> {
                val (id, rest) = field.split('=', limit = 2)
                val (steps, state) = rest.split(':', limit = 2)
                require(steps.toInt() >= 0 && STATE.matches(state))
                return id to Seen(steps.toInt(), state)
            }
        }
    }

    /** [urgent]: worth answering now, not only steps. [more]: the text goes on, and [cursor] leads to the next part. */
    data class Delta(val text: String, val urgent: Boolean, val cursor: Cursor, val more: Boolean = false)

    private const val RECENT = 32

    /** The text goes out twice in one answer, as JSON, and the relay takes 1 MiB. */
    private const val PART_BYTES = 480_000

    private val BASE64 = Base64.getUrlEncoder().withoutPadding()

    private fun fingerprint(of: Iterable<String>): String {
        val sha = MessageDigest.getInstance("SHA-256")
        of.forEach { sha.update(it.toByteArray()) }
        return BASE64.encodeToString(sha.digest().copyOf(12))
    }

    fun cursor(rows: List<DeskTranscript.Row>, views: List<DeskTaskView>): Cursor = cursorAt(versions(rows), views)

    private fun versions(rows: List<DeskTranscript.Row>): List<String> =
        rows.map { fingerprint(listOf("${it.turn.runId}\u0000${it.turn.atMs}\u0000${DeskTranscript.row(it)}")) }

    private fun cursorAt(versions: List<String>, views: List<DeskTaskView>) = Cursor(
        versions.size, views.associate { it.taskId to Cursor.Seen(it.stepsBefore + it.steps.size, stateOf(it)) },
        fingerprint(versions.dropLast(RECENT)), versions.takeLast(RECENT),
    )

    /** What is new after [since]; everything when that is null or belongs to another history. */
    fun since(rows: List<DeskTranscript.Row>, views: List<DeskTaskView>, since: Cursor?): Delta {
        val versions = versions(rows)
        val from = since?.takeIf { it.turns <= rows.size && (it.prefix == null || it.prefix == fingerprint(versions.take(it.turns - it.recent.size))) }
        val fresh = rows.filterIndexed(unread(versions, from))
        val lines = ArrayList<String>()
        fresh.map(DeskTranscript::row).filterTo(lines, String::isNotBlank)
        var urgent = fresh.any { it.turn.outcome.isNotBlank() || DeskTurn.failure(it.turn) != null }
        for (view in views) {
            val seen = from?.tasks?.get(view.taskId)
            val state = stateOf(view)
            if (seen != null && seen.state == state && view.state != DeskTaskPhase.NeedsYou) {
                val new = view.steps.drop((seen.steps - view.stepsBefore).coerceAtLeast(0))
                if (new.isNotEmpty()) lines += "- task_id ${view.taskId} · ${view.title} · new steps: ${new.joinToString(" → ", transform = DeskStep::text)}"
            } else if (seen == null || seen.state != state || seen.steps != view.stepsBefore + view.steps.size) {
                if (view.state != DeskTaskPhase.Running && view.state != DeskTaskPhase.Queued) urgent = true
                DeskBoard.render(listOf(view))?.let(lines::add)
            }
        }
        return part(lines.joinToString("\n"), urgent, since, next = cursorAt(versions, views))
    }

    /** Which turns are new. A turn that changed is told again. */
    private fun unread(versions: List<String>, from: Cursor?): (Int, Any) -> Boolean {
        if (from == null) return { _, _ -> true }
        val known = from.recent.toMutableList()
        val sure = from.turns - from.recent.size
        return { i, _ -> i >= sure && !known.remove(versions[i]) }
    }

    /** One answer's worth of the text. The cursor stays the old one until all of it was read. */
    private fun part(whole: String, urgent: Boolean, since: Cursor?, next: Cursor): Delta {
        val read = since?.part?.takeIf { it.length <= whole.length && it.hash == fingerprint(listOf(whole.substring(0, it.length))) }?.length ?: 0
        val end = partEnd(whole, read)
        val text = whole.substring(read, end)
        if (end == whole.length) return Delta(text, urgent || read > 0, next)
        val part = Cursor.Part(end, fingerprint(listOf(whole.substring(0, end))))
        return Delta(text, urgent = true, (since ?: Cursor(0)).copy(part = part), more = true)
    }

    /** As far as the room goes. It ends after a line when there is one in the second half, and never inside a character. */
    private fun partEnd(text: String, start: Int): Int {
        var room = PART_BYTES
        val full = (start until text.length).firstOrNull { i ->
            room -= bytesInJson(text[i])
            room < 0
        } ?: return text.length
        val line = text.lastIndexOf('\n', full - 1) + 1
        return when {
            line > start + (full - start) / 2 -> line
            full - 1 > start && text[full - 1].isHighSurrogate() -> full - 1
            else -> full
        }
    }

    private fun bytesInJson(c: Char): Int = when {
        c in "\"\\\n\r\t\b\u000C" -> 2
        c < ' ' -> 6
        c.code < 0x80 -> 1
        c.code < 0x800 || c.isSurrogate() -> 2
        else -> 3
    }

    /** The state, the place in the queue and the question. When one of them changes, the task is told again. */
    private fun stateOf(view: DeskTaskView): String {
        val question = view.need?.let { need ->
            val words = listOf(need.prompt.orEmpty(), need.action?.name.orEmpty()) + need.options.orEmpty()
            fingerprint(words.map { "${it.length}:$it" })
        }
        return listOfNotNull(view.state.name, view.position, question).joinToString(".")
    }
}
