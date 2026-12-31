package com.shlok.ezer.core.engine.screen.user

import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.screen.Untrusted
import com.shlok.ezer.core.engine.prompt.Feedback
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What the model is told about a screen the user sent. */
object UserScreenPrompt {
    const val GIST_CHARS: Int = 80
    private val TIME = DateTimeFormatter.ofPattern("MMM d HH:mm", Locale.ENGLISH)

    fun time(at: Long, zone: ZoneId): String = TIME.format(Instant.ofEpochMilli(at).atZone(zone))

    /** In place of the message. [s] is null when it is gone. */
    fun said(id: String, s: UserScreen?, words: String, zone: ZoneId): String {
        if (s == null) return listOf(Feedback.format("user_screen.missing", "id" to id), words).filter { it.isNotBlank() }.joinToString("\n")
        val key = (if (s.blocked) "user_screen.blocked" else "user_screen.sent") + if (words.isBlank()) "" else "_with_words"
        return Feedback.format(key, "app" to s.app, "time" to time(s.takenAt, zone), "words" to words)
    }

    /** What stands on it. [noWords]: the user wrote nothing. [askVision]: another model can look at the picture. */
    fun detail(s: UserScreen, noWords: Boolean, askVision: Boolean, zone: ZoneId): String {
        if (s.blocked) return Feedback["user_screen.blocked_reply"]
        val lines = if (s.lines.isEmpty()) Feedback["user_screen.no_text"] else Untrusted.wrap(s.lines.joinToString("\n") { "(${it.x},${it.y}) ${it.text}" })
        val pkg = s.packageName?.takeIf { it != s.app }?.let { "($it)" }.orEmpty()
        return listOfNotNull(
            Feedback.format("user_screen.detail", "id" to s.id, "app" to s.app, "package" to pkg, "time" to time(s.takenAt, zone), "lines" to lines),
            if (askVision) Feedback["user_screen.ask_vision"] else null, if (noWords) Feedback["user_screen.no_words"] else null,
        ).joinToString("\n\n")
    }

    /** One line for a screen of an earlier turn. */
    fun earlier(id: String, s: UserScreen?, zone: ZoneId): String {
        if (s == null) return Feedback.format("user_screen.missing", "id" to id)
        val at = arrayOf("id" to id, "app" to s.app, "time" to time(s.takenAt, zone))
        if (s.blocked) return Feedback.format("user_screen.earlier_blocked", *at)
        return gist(s)?.let { Feedback.format("user_screen.earlier", *at, "gist" to it) } ?: Feedback.format("user_screen.earlier_blank", *at)
    }

    /** How its text begins. */
    fun gist(s: UserScreen): String? {
        val all = s.lines.map { it.text }.filter { it.length > 1 }.joinToString(" ")
        return if (all.length > GIST_CHARS) all.takeWhole(GIST_CHARS) + "\u2026" else all.ifEmpty { null }
    }

    /** [text] with a line for each screen in it. */
    fun collapse(text: String, lookup: (String) -> UserScreen?, zone: ZoneId): String {
        val p = UserScreenMessage.parse(text)
        return if (!p.hasScreen) text else (p.screens.map { earlier(it, lookup(it), zone) } + p.words.replace('\n', ' ')).filter { it.isNotBlank() }.joinToString(" ")
    }
}
