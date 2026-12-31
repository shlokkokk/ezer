package com.shlok.ezer.core.engine.frontdesk

import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.context.ContextBuilder
import com.shlok.ezer.core.engine.agent.context.ContextKind
import com.shlok.ezer.core.engine.model.TokenEstimate
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role

internal fun List<Part>.text(): String = filterIsInstance<Part.Text>().joinToString("", transform = Part.Text::text)

/**
 * The conversation as the model gets it. The last [maxMessages] go out as they are; earlier ones are shortened into one note, see [Earlier].
 * It can be used from several threads.
 */
internal class DeskHistory(private val maxMessages: Int, contextTokens: Int) {
    private val messages = ArrayList<Message>()
    private val earlier = Earlier(contextTokens)

    /** What the assistant said before the user said anything. A conversation cannot start with the assistant, so the instructions tell it. */
    private val opening = StringBuilder()

    @Synchronized fun remember(text: String) {
        if (messages.isEmpty()) opening.appendLine(text) else messages += Message(Role.Assistant, listOf(Part.Text(text)), Author.Ezer)
    }

    @Synchronized fun instructions(system: String): String =
        if (opening.isEmpty()) system else "$system\n\nYou opened the conversation by saying:\n$opening"

    /** The note comes last: it changes, and what the service keeps of the conversation before it stays usable. */
    @Synchronized fun toSend(): List<Message> = messages + listOfNotNull(earlier.note)

    @Synchronized fun add(message: Message) {
        messages += message
        trim()
    }

    /** Adds a line on the user's side. */
    @Synchronized fun addUser(text: String, author: Author) {
        join(Role.User, text, author)
        trim()
    }

    @Synchronized fun seed(prior: List<Turn>) {
        if (messages.isNotEmpty()) return
        for (turn in prior) {
            if (turn.userText.isNotBlank()) join(Role.User, DeskTranscript.user(turn), Author.User)
            if (turn.outcome.isNotBlank() && messages.isNotEmpty()) join(Role.Assistant, DeskTranscript.ezer(turn), Author.Ezer)
        }
        trim()
    }

    /** Puts the words of [written] after the results that follow it. Some services refuse a user message right after results. */
    @Synchronized fun moveWordsToEnd(written: Message) {
        val at = messages.indexOfLast { it === written }
        if (at >= 0) messages[at] = written.copy(parts = written.parts.filter { it !is Part.Text })
        add(Message(Role.Assistant, listOf(Part.Text(written.parts.text())), Author.Ezer))
    }

    /** Services want the two sides to take turns, so a second line of the same side joins the first. */
    private fun join(role: Role, text: String, author: Author) {
        val last = messages.lastOrNull()?.takeIf { m -> m.role == role && m.parts.all { it is Part.Text } }
        if (last == null) {
            messages += Message(role, listOf(Part.Text(text)), author)
        } else {
            val by = if (author == Author.User) author else last.author
            messages[messages.lastIndex] = Message(role, listOf(Part.Text(last.parts.text() + "\n" + text)), by)
        }
    }

    /** Cuts whole turns off the front, so that what is left starts with the user and has every result behind its call. */
    private fun trim() {
        while (messages.size > maxMessages) {
            val rest = messages.drop(1)
            val start = listOf<(Message) -> Boolean>(
                { it.role == Role.User && it.author == Author.User },
                // A long stretch of news, and the user said nothing: it starts with a piece of news then.
                { it.role == Role.User },
                { it.role != Role.Tool },
            ).firstNotNullOfOrNull { isStart -> rest.indexOfFirst(isStart).takeIf { it >= 0 } } ?: rest.size
            val cut = messages.subList(0, start + 1)
            cut.forEach(earlier::add)
            cut.clear()
        }
    }

    /** The turns that were cut off, a line each. The first few stay, because they say what it is about; then the latest that fit. */
    private class Earlier(contextTokens: Int) {
        private class Line(val byUser: Boolean, val text: String) {
            val prefix get() = if (byUser) "The user said: " else "Ezer replied: "
            override fun toString() = prefix + text
        }

        private val maxTokens = if (contextTokens > 0) minOf(LlmBrain.FOLDED_MAX_TOKENS, contextTokens / 8) else LlmBrain.FOLDED_MAX_TOKENS
        private val first = ArrayList<Line>()
        private val latest = ArrayDeque<Line>()
        private var firstComplete = false
        private var leftOut: Int? = null

        var note: Message? = null
            private set

        fun add(message: Message) {
            val byUser = message.role == Role.User && message.author == Author.User
            val text = message.parts.text().replace('\n', ' ').trim()
            if (text.isEmpty() || !byUser && message.role != Role.Assistant) return
            val short = if (text.length > LlmBrain.FOLDED_LINE_MAX_CHARS) text.takeWhole(LlmBrain.FOLDED_LINE_MAX_CHARS) + "…" else text
            if (byUser && first.count(Line::byUser) >= LlmBrain.FOLDED_HEAD_TURNS) firstComplete = true
            (if (firstComplete) latest else first) += Line(byUser, ContextBuilder.escapeBody(short))
            dropLoneReplies()
            while (cost(body(first)) > maxTokens && dropOne()) dropLoneReplies()
            note = body(if (cost(body(first)) <= maxTokens) first else listOf(cutToFit(first.single()) ?: return clearNote()))
                .let { Message(Role.User, listOf(Part.Text(it)), Author.Ezer, uncached = true) }
        }

        private fun clearNote() {
            note = null
        }

        private fun dropOne(): Boolean {
            val line = latest.removeFirstOrNull() ?: if (first.size > 1) first.removeAt(first.lastIndex) else return false
            // Something is missing from here on, so nothing more can be added to the first ones.
            firstComplete = true
            leaveOut(line)
            return true
        }

        /** An answer means nothing without its question. */
        private fun dropLoneReplies() {
            while (latest.firstOrNull()?.byUser == false) leaveOut(latest.removeFirst())
        }

        private fun leaveOut(line: Line) {
            leftOut = (leftOut ?: 0) + if (line.byUser) 1 else 0
        }

        private fun body(first: List<Any>): String {
            val gap = leftOut?.let { "(${maxOf(1, it)} turns in between are left out.)" }
            val lines = listOf(LlmBrain.FOLDED_HEADER) + first + listOfNotNull(gap) + latest
            return ContextBuilder.envelope(ContextKind.PriorTurns, "earlier turns of this conversation", lines.joinToString("\n"))
        }

        private fun cost(text: String): Int = TokenEstimate.of(text)

        private fun cutToFit(line: Line): String? {
            val room = maxTokens - cost(body(listOf(line.prefix)))
            return TokenEstimate.clip(line.text, room).ifEmpty { null }?.let { line.prefix + it }
        }
    }
}
