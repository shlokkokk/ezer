package com.shlok.ezer.core.engine.frontdesk

import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.talk.DeskTurn
import java.util.Locale

/** A conversation as text, for the front desk itself and for other assistants that read along. */
object DeskTranscript {
    /** Something that hangs on a turn, such as a file. */
    data class Item(val id: String, val name: String, val size: Long?, val kind: String = "file")

    data class Row(val turn: Turn, val items: List<Item> = emptyList())

    fun user(turn: Turn): String = if (turn.via == null) turn.userText else "(via ${turn.via}) ${turn.userText}"

    /** With the task when the turn only tells about one, so that it can be asked about. */
    fun ezer(turn: Turn): String {
        val task = if (turn.status == DeskTurn.REPORT_STATUS) turn.deskTasks.singleOrNull() else null
        return turn.outcome + if (task == null) "" else "\n[task_id $task]"
    }

    fun row(row: Row): String = buildList {
        val turn = row.turn
        if (turn.userText.isNotBlank()) add("User${turn.via?.let { " (via $it)" }.orEmpty()}: ${turn.userText}")
        val failure = DeskTurn.failure(turn)
        if (turn.outcome.isNotBlank()) {
            add("Ezer: ${ezer(turn)}")
            if (failure != null) add("Ezer could not finish its reply: $failure")
        } else {
            (failure ?: turn.note.takeUnless { DeskTurn.isDesk(turn) })?.let { add("Ezer could not reply: $it") }
        }
        if (turn.status == DeskTurn.STATUS) turn.deskTasks.mapTo(this) { "  started task_id $it" }
        row.items.mapTo(this) { "  ${it.kind} ${it.id}: ${it.name}${it.size?.let { size -> " (${readable(size)})" }.orEmpty()}" }
    }.joinToString("\n")

    fun active(views: List<DeskTaskView>): String? = DeskBoard.render(views)

    fun render(rows: List<Row>, views: List<DeskTaskView>): String {
        val said = rows.map(::row).filter(String::isNotBlank).joinToString("\n")
        val running = active(views)?.let { "In progress:\n$it" }.orEmpty()
        return listOf(said, running).filter(String::isNotEmpty).joinToString("\n\n")
    }

    private fun readable(bytes: Long): String = when {
        bytes < 1 shl 10 -> "$bytes B"
        bytes < 1 shl 20 -> "%.0f KB".format(Locale.ROOT, bytes / 1024.0)
        else -> "%.1f MB".format(Locale.ROOT, bytes / 1048576.0)
    }
}
