package com.shlok.ezer.core.frontdesk

import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.talk.DeskTurn
import java.security.MessageDigest
import java.util.Base64

object DeskTranscript {
    
    data class Item(val id: String, val name: String, val size: Long?, val kind: String = "file")

    
    data class Row(val turn: Turn, val items: List<Item> = emptyList())

    
    fun user(turn: Turn): String = turn.via?.let { "(via $it) ${turn.userText}" } ?: turn.userText

    
    fun ezer(turn: Turn): String {
        val reportOf = turn.deskTasks.singleOrNull()?.takeIf { turn.status == DeskTurn.REPORT_STATUS }
        return reportOf?.let { "${turn.outcome}\n[task_id $it]" } ?: turn.outcome
    }

    
    fun row(row: Row): String = buildList {
        val turn = row.turn
        if (turn.userText.isNotBlank()) add("User${turn.via?.let { " (via $it)" } ?: ""}: ${turn.userText}")
        val failure = DeskTurn.failure(turn) ?: turn.note?.takeIf { !DeskTurn.isDesk(turn) && turn.outcome.isBlank() }
        when {
            turn.outcome.isNotBlank() -> {
                add("Ezer: ${ezer(turn)}")
                DeskTurn.failure(turn)?.let { add("Ezer could not finish its reply: $it") }
            }
            failure != null -> add("Ezer could not reply: $failure")
        }
        if (turn.status == DeskTurn.STATUS) turn.deskTasks.forEach { add("  started task_id $it") }
        row.items.forEach { add("  ${it.kind} ${it.id}: ${it.name}${it.size?.let { s -> " (${bytes(s)})" } ?: ""}") }
    }.joinToString("\n")

    
    fun active(views: List<DeskTaskView>): String? = DeskBoard.render(views)

    
    fun render(rows: List<Row>, views: List<DeskTaskView>): String = listOfNotNull(
        rows.map(::row).filter { it.isNotBlank() }.joinToString("\n").takeIf { it.isNotBlank() },
        active(views)?.let { "In progress:\n$it" },
    ).joinToString("\n\n")

    private fun bytes(n: Long): String = when {
        n >= 1L shl 20 -> String.format(java.util.Locale.ROOT, "%.1f MB", n / 1048576.0)
        n >= 1L shl 10 -> String.format(java.util.Locale.ROOT, "%.0f KB", n / 1024.0)
        else -> "$n B"
    }
}

object DeskFeed {
    
    data class Cursor(
        val turns: Int,
        val tasks: Map<String, Seen> = emptyMap(),
        val prefix: String? = null,
        val recent: List<String> = emptyList(),
        val part: Part? = null,
    ) {
        data class Seen(val steps: Int, val state: String)

        /** The first [length] letters after this cursor are delivered. [hash] tells whether they are still the same. */
        data class Part(val length: Int, val hash: String)

        
        fun encode(): String {
            val body = buildString {
                part?.let { append(it.length).append('.').append(it.hash).append('|') }
                append(turns)
                if (prefix != null) {
                    append(',').append(prefix)
                    recent.forEach { append(',').append(it) }
                }
                tasks.forEach { (id, s) -> append(';').append(id).append('=').append(s.steps).append(':').append(s.state) }
            }
            return Base64.getUrlEncoder().withoutPadding().encodeToString(body.toByteArray(Charsets.UTF_8))
        }

        companion object {
            
            fun decode(text: String?): Cursor? = runCatching {
                val all = String(Base64.getUrlDecoder().decode(text!!.trim()), Charsets.UTF_8)
                val part = PART.find(all)
                val body = all.substring(part?.value?.length ?: 0)
                val parts = body.split(';')
                val tasks = parts.drop(1).associate { p ->
                    val (id, rest) = p.split('=', limit = 2)
                    val (steps, state) = rest.split(':', limit = 2)
                    id to Seen(steps.toInt(), state)
                }
                val history = parts[0].split(',')
                val count = history.first().toInt().also { require(it >= 0) }
                val recent = history.drop(2)
                require(recent.size <= minOf(count, WINDOW))
                Cursor(count, tasks, history.getOrNull(1), recent, part?.destructured?.let { (length, hash) -> Part(length.toInt(), hash) })
            }.getOrNull()

            private val PART = Regex("^(\\d+)\\.([A-Za-z0-9_-]+)\\|")
        }
    }

    
    /** With [more] the text is only a part, and [cursor] leads to the next one. */
    data class Delta(val text: String, val urgent: Boolean, val cursor: Cursor, val more: Boolean = false)

    /** Bytes of JSON. The text goes out twice in one answer, and the relay takes 1 MiB. */
    private const val PART_BYTES = 480_000

    private const val WINDOW = 32
    private fun versions(rows: List<DeskTranscript.Row>): List<String> {
        val digest = MessageDigest.getInstance("SHA-256")
        val encoder = Base64.getUrlEncoder().withoutPadding()
        return rows.map { row ->
            val content = "${row.turn.runId}\u0000${row.turn.atMs}\u0000${DeskTranscript.row(row)}"
            encoder.encodeToString(digest.digest(content.toByteArray()).copyOf(12))
        }
    }

    private fun prefixOf(versions: List<String>, count: Int): String {
        val hash = MessageDigest.getInstance("SHA-256")
        for (i in 0 until count) hash.update(versions[i].toByteArray())
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hash.digest().copyOf(12))
    }

    
    fun cursor(rows: List<DeskTranscript.Row>, views: List<DeskTaskView>): Cursor =
        cursorOf(versions(rows), views)

    private fun cursorOf(versions: List<String>, views: List<DeskTaskView>): Cursor = Cursor(
        versions.size, views.associate { it.taskId to Cursor.Seen(it.steps.size, key(it)) },
        prefixOf(versions, (versions.size - WINDOW).coerceAtLeast(0)), versions.takeLast(WINDOW),
    )

    fun since(rows: List<DeskTranscript.Row>, views: List<DeskTaskView>, since: Cursor?): Delta {
        val versions = versions(rows)
        val now = cursorOf(versions, views)
        val from = if (since == null) 0 else since.turns - since.recent.size
        val restart = since == null || since.turns > rows.size ||
            (since.prefix != null && prefixOf(versions, from) != since.prefix)
        val fresh = if (restart) rows else {
            val seen = since.recent.toMutableList()
            rows.filterIndexed { i, _ -> i >= from && !seen.remove(versions[i]) }
        }
        val lines = mutableListOf<String>()
        var urgent = fresh.any { it.turn.outcome.isNotBlank() || DeskTurn.failure(it.turn) != null }
        fresh.map(DeskTranscript::row).filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.let { lines += it.joinToString("\n") }
        val changed = views.filter { v ->
            val seen = since?.tasks?.get(v.taskId)
            restart || seen == null || seen.state != key(v) || seen.steps != v.steps.size
        }
        changed.forEach { v ->
            val seen = since?.tasks?.get(v.taskId)
            if (!restart && seen != null && seen.state == key(v) && v.state != DeskTaskPhase.NeedsYou) {
                v.steps.drop(seen.steps).takeIf { it.isNotEmpty() }?.let { steps ->
                    lines += "- task_id ${v.taskId} · ${v.title} · new steps: " + steps.joinToString(" → ") { it.text }
                }
            } else {
                if (v.state != DeskTaskPhase.Running && v.state != DeskTaskPhase.Queued) urgent = true
                DeskBoard.render(listOf(v))?.let { lines += it }
            }
        }
        val whole = lines.joinToString("\n")
        val start = since?.part?.takeIf { it.length <= whole.length && hashOf(whole, it.length) == it.hash }?.length ?: 0
        val end = partEnd(whole, start)
        if (end == whole.length) return Delta(whole.substring(start), urgent || start > 0, now)
        val next = (since ?: Cursor(0)).copy(part = Cursor.Part(end, hashOf(whole, end)))
        return Delta(whole.substring(start, end), true, next, more = true)
    }

    private fun hashOf(text: String, length: Int): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(text.substring(0, length).toByteArray()).copyOf(12))

    /** Ends a part at a line break if there is one in its second half, and never inside a character. */
    private fun partEnd(text: String, start: Int): Int {
        var left = PART_BYTES
        var end = start
        while (end < text.length) {
            val c = text[end]
            left -= when {
                c == '"' || c == '\\' || c in "\n\r\t\b\u000C" -> 2
                c < ' ' -> 6
                c.code < 0x80 -> 1
                c.code < 0x800 || c.isSurrogate() -> 2
                else -> 3
            }
            if (left < 0) break
            end++
        }
        if (end == text.length) return end
        val line = text.lastIndexOf('\n', end - 1) + 1
        return if (line > start + (end - start) / 2) line else if (text[end - 1].isHighSurrogate()) end - 1 else end
    }

    
    private fun key(v: DeskTaskView): String =
        listOfNotNull(v.state.name, v.position?.toString(), v.need?.let(::needKey)).joinToString(".")

    
    private fun needKey(need: DeskNeed): String {
        val question = buildString {
            for (part in listOf(need.prompt.orEmpty(), need.action?.name.orEmpty()) + need.options.orEmpty()) {
                append(part.length).append(':').append(part)
            }
        }
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(question.toByteArray())
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hash.copyOf(12))
    }
}
