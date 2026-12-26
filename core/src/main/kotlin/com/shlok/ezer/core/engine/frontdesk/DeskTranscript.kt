package com.shlok.ezer.core.engine.frontdesk

import com.shlok.ezer.core.agent.Turn
import java.security.MessageDigest
import java.util.Base64

object DeskTranscript {
    data class Item(
        val id: String,
        val name: String,
        val size: Long? = null,
        val kind: String? = null,
    )

    data class Row(
        val turn: Turn,
        val items: List<Item> = emptyList(),
    )

    fun user(turn: Turn): String {
        val via = turn.via?.trim()?.takeIf { it.isNotEmpty() }?.let { " (via $it)" }.orEmpty()
        return if (turn.userText.isBlank()) "" else "User$via: ${turn.userText}"
    }

    fun ezer(turn: Turn): String =
        if (turn.outcome.isBlank()) "" else "Ezer: ${turn.outcome}"

    fun row(row: Row): String {
        val lines = mutableListOf<String>()
        val u = user(row.turn)
        if (u.isNotEmpty()) lines += u
        if (row.items.isNotEmpty()) {
            lines += "Files: " + row.items.joinToString(", ") { it.name }
        }
        val e = ezer(row.turn)
        if (e.isNotEmpty()) lines += e
        return lines.joinToString("\n")
    }

    fun active(views: List<DeskTaskView>): String {
        val board = DeskBoard.render(views) ?: return ""
        return "Active tasks:\n$board"
    }

    fun render(rows: List<Row>, views: List<DeskTaskView>): String {
        val sections = mutableListOf<String>()
        val body = rows.map(::row).filter { it.isNotEmpty() }.joinToString("\n\n")
        if (body.isNotEmpty()) sections += body
        val board = active(views)
        if (board.isNotEmpty()) sections += board
        return sections.joinToString("\n\n")
    }
}

object DeskFeed {
    private const val WINDOW = 32
    private const val PART_BYTES = 480_000
    private val URL_ENCODER = Base64.getUrlEncoder().withoutPadding()
    private val URL_DECODER = Base64.getUrlDecoder()

    data class Cursor(
        val turns: Int,
        val tasks: Map<String, Seen> = emptyMap(),
        val prefix: String? = null,
        val recent: List<String> = emptyList(),
        val part: Part? = null,
    ) {
        data class Seen(val steps: Int, val state: String)
        data class Part(val length: Int, val hash: String)

        fun encode(): String {
            val partSeg = part?.let { "${it.length}.${it.hash}|" }.orEmpty()
            val turnSeg = buildString {
                append(turns)
                if (prefix != null) {
                    append(',').append(prefix)
                    for (r in recent) append(',').append(r)
                }
            }
            val taskSeg = if (tasks.isEmpty()) "" else {
                ";" + tasks.entries.sortedBy { it.key }.joinToString(",") { (id, seen) ->
                    "$id=${seen.steps}:${seen.state}"
                }
            }
            val raw = "$partSeg$turnSeg$taskSeg"
            return URL_ENCODER.encodeToString(raw.toByteArray(Charsets.UTF_8))
        }

        companion object {
            private val PART = Regex("""^(\d+)\.([0-9a-fA-F]+)\|(.*)$""", RegexOption.DOT_MATCHES_ALL)

            fun decode(raw: String?): Cursor? {
                if (raw.isNullOrBlank()) return null
                return try {
                    val decoded = String(URL_DECODER.decode(raw), Charsets.UTF_8)
                    val partMatch = PART.matchEntire(decoded)
                    val part = partMatch?.let { Part(it.groupValues[1].toInt(), it.groupValues[2]) }
                    val rest = partMatch?.groupValues?.get(3) ?: decoded
                    val semi = rest.indexOf(';')
                    val turnPart = if (semi >= 0) rest.substring(0, semi) else rest
                    val taskPart = if (semi >= 0) rest.substring(semi + 1) else ""
                    val pieces = turnPart.split(',')
                    val turns = pieces[0].toInt()
                    if (turns < 0) return null
                    val prefix = pieces.getOrNull(1)?.takeIf { it.isNotEmpty() }
                    val recent = if (pieces.size > 2) pieces.drop(2).filter { it.isNotEmpty() } else emptyList()
                    val tasks = LinkedHashMap<String, Seen>()
                    if (taskPart.isNotEmpty()) {
                        for (entry in taskPart.split(',')) {
                            val eq = entry.indexOf('=')
                            val colon = entry.indexOf(':', eq + 1)
                            if (eq > 0 && colon > eq) {
                                val id = entry.substring(0, eq)
                                val steps = entry.substring(eq + 1, colon).toInt()
                                if (steps < 0) return null
                                val state = entry.substring(colon + 1)
                                tasks[id] = Seen(steps, state)
                            }
                        }
                    }
                    if (part != null && part.length < 0) return null
                    Cursor(turns = turns, tasks = tasks, prefix = prefix, recent = recent, part = part)
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    data class Delta(
        val text: String,
        val urgent: Boolean,
        val cursor: Cursor,
        val more: Boolean = false,
    )

    fun cursor(rows: List<DeskTranscript.Row>, views: List<DeskTaskView>): Cursor =
        cursor(rows, views, emptyMap())

    fun cursor(
        rows: List<DeskTranscript.Row>,
        views: List<DeskTaskView>,
        stepCounts: Map<String, Int>,
    ): Cursor {
        val hashes = rows.map(::rowHash)
        val prefix = prefixHash(hashes)
        val recent = hashes.takeLast(WINDOW)
        val tasks = views.associate { it.taskId to Cursor.Seen(stepCounts[it.taskId] ?: it.steps.size, it.state.name) }
        return Cursor(turns = rows.size, tasks = tasks, prefix = prefix, recent = recent)
    }

    fun since(
        rows: List<DeskTranscript.Row>,
        views: List<DeskTaskView>,
        since: Cursor?,
    ): Delta = since(rows, views, since, emptyMap())

    fun since(
        rows: List<DeskTranscript.Row>,
        views: List<DeskTaskView>,
        since: Cursor?,
        stepCounts: Map<String, Int>,
    ): Delta {
        val hashes = rows.map(::rowHash)
        val fullCursor = Cursor(
            turns = rows.size,
            tasks = views.associate { it.taskId to Cursor.Seen(stepCounts[it.taskId] ?: it.steps.size, it.state.name) },
            prefix = prefixHash(hashes),
            recent = hashes.takeLast(WINDOW),
        )
        val reset = since == null || since.turns < 0 || since.turns > rows.size || !prefixMatches(hashes, since)
        val startTurn = if (reset) 0 else since!!.turns
        val newRows = rows.subList(startTurn, rows.size)
        // Check task cursor step counter (monotonic when provided) before limiting rendered view list.
        val changedViews = views.filter { v ->
            val currentSteps = stepCounts[v.taskId] ?: v.steps.size
            val prev = if (reset) null else since?.tasks?.get(v.taskId)
            prev == null || prev.state != v.state.name || prev.steps != currentSteps
        }
        val urgent = changedViews.any { it.state == DeskTaskPhase.NeedsYou || it.state == DeskTaskPhase.Failed }
        val textBuilder = mutableListOf<String>()
        val rowText = newRows.map(DeskTranscript::row).filter { it.isNotEmpty() }.joinToString("\n\n")
        if (rowText.isNotEmpty()) textBuilder += rowText
        if (changedViews.isNotEmpty()) {
            val board = DeskTranscript.active(changedViews)
            if (board.isNotEmpty()) textBuilder += board
        }
        val fullText = textBuilder.joinToString("\n\n")
        if (fullText.isEmpty() && since?.part == null) {
            return Delta(text = "", urgent = false, cursor = fullCursor, more = false)
        }
        val startOffset = since?.part?.let { p ->
            if (!reset && p.length in 0..fullText.length && shortHash(fullText.substring(0, p.length)) == p.hash) {
                p.length
            } else {
                0
            }
        } ?: 0
        val end = partEnd(fullText, startOffset)
        val chunk = fullText.substring(startOffset, end)
        val more = end < fullText.length
        val outCursor = if (more) {
            val nextPart = Cursor.Part(end, shortHash(fullText.substring(0, end)))
            if (reset) {
                // Use a fresh empty-prefix base so page 2 advances instead of resetting forever.
                Cursor(
                    turns = 0,
                    tasks = emptyMap(),
                    prefix = prefixHash(emptyList()),
                    recent = emptyList(),
                    part = nextPart,
                )
            } else {
                Cursor(
                    turns = startTurn,
                    tasks = since!!.tasks,
                    prefix = since.prefix,
                    recent = since.recent,
                    part = nextPart,
                )
            }
        } else {
            fullCursor
        }
        return Delta(text = chunk, urgent = urgent, cursor = outCursor, more = more)
    }

    private fun partEnd(text: String, start: Int): Int {
        if (start >= text.length) return text.length
        var bytes = 0
        var i = start
        while (i < text.length) {
            val ch = text[i]
            val cost = jsonEscapedByteCount(ch)
            if (bytes + cost > PART_BYTES && i > start) break
            bytes += cost
            i++
        }
        var end = i
        if (end < text.length) {
            val half = start + (end - start) / 2
            val nl = text.lastIndexOf('\n', end - 1)
            if (nl >= half) end = nl + 1
        }
        // Guard end > start before inspecting text[end - 1] for a dangling high surrogate.
        if (end > start && end < text.length && Character.isHighSurrogate(text[end - 1]) && Character.isLowSurrogate(text[end])) {
            end--
        }
        return end
    }

    private fun jsonEscapedByteCount(ch: Char): Int = when (ch) {
        '"', '\\', '\n', '\r', '\t', '\b', '\u000C' -> 2
        else -> when {
            ch.code < 0x20 -> 6
            ch.code < 0x80 -> 1
            ch.code < 0x800 -> 2
            Character.isSurrogate(ch) -> 2
            else -> 3
        }
    }

    private fun prefixMatches(hashes: List<String>, since: Cursor): Boolean {
        if (since.prefix == null) return true
        val slice = hashes.subList(0, since.turns.coerceAtMost(hashes.size))
        return prefixHash(slice) == since.prefix
    }

    private fun rowHash(row: DeskTranscript.Row): String = shortHash(DeskTranscript.row(row))

    private fun prefixHash(hashes: List<String>): String = shortHash(hashes.joinToString("\n"))

    private fun shortHash(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }
}
