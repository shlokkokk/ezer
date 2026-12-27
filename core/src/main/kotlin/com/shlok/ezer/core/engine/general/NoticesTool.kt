package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.engine.tool.Leaves
import com.shlok.ezer.core.engine.tool.RunningCall
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.engine.tool.failed
import com.shlok.ezer.core.engine.tool.textAt
import com.shlok.ezer.core.engine.proactive.DigestLevel
import com.shlok.ezer.core.engine.proactive.DigestView
import com.shlok.ezer.core.engine.proactive.NoticeSource
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.agent.NoticeTurn
import com.shlok.ezer.core.screen.observation.Untrusted
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** What the notifications said. Everything in them was written by others, so each piece is wrapped by itself. Nothing of it is noted for later. */
internal class NoticesTool(private val notices: NoticeSource) : GeneralTool("notices_read", Verb.NoticesRead, Risk.Read, Leaves.Nothing, null) {
    override val sheet = sheet(
        "day" to textField("summary and messages views only. Which day: today (default) or yesterday.", DAYS),
        "view" to textField("summary (default): counts per app and the notes already written about that day. messages: the notification text itself, oldest first. " +
            "days, weeks, months: the daily, weekly or monthly digests Ezer has stored, newest first.", listOf("summary", "messages") + LEVELS.keys),
        "app" to textField("Only this app: its name or package as listed by a summary call. Leave out for all apps."),
        "query" to textField("Not for summary. Keep only items whose chat name, sender or text contains this exact piece of text (one name or phrase, not a list of keywords)."),
        "offset" to wholeField("Item to start from, taken from nextOffset of the previous call with the same day and view (default 0).", 0),
        about = Prompts.tool("notices_read", "page" to PAGE),
    )

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val day = args.choice("day", DAYS) ?: DAYS.first()
        val view = args.choice("view", listOf("summary", "messages") + LEVELS.keys) ?: "summary"
        val app = args.text("app", max = 200)?.trim()
        val query = args.text("query", max = 200)?.trim()
        val from = args.whole("offset", 0, Int.MAX_VALUE) ?: 0
        val level = LEVELS[view]
        return if (level != null) digests(view, level, app, query, from) else ofDay(day, view == "messages", app, query, from)
    }

    private suspend fun ofDay(day: String, messages: Boolean, app: String?, query: String?, from: Int): ToolExecution {
        val zone = notices.zone
        val date = Instant.ofEpochMilli(notices.now()).atZone(zone).toLocalDate().minusDays(if (day == DAYS.first()) 0 else 1)
        val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val read = notices.read(start, end) ?: return unreadable()
        val entries = read.entries.filter { fits(app, it.packageName) }
        return answer {
            put("day", day)
            put("recordedSince", minute(read.sinceMs, zone))
            if (read.sinceMs > start) put("incomplete", true)
            if (read.withheldApps > 0) put("appsWithheld", read.withheldApps)
            if (messages) {
                val found = entries.filter { e -> query == null || listOfNotNull(e.title, e.sender, e.text).any { it.contains(query, ignoreCase = true) } }
                put("total", found.size)
                page("items", found.mapIndexed { i, e -> buildJsonObject {
                    put("n", i); put("time", clock(e.atMs)); put("app", name(e.packageName))
                    e.group?.let { put("kind", if (it) "group chat" else "private chat") }
                    named("chat", e.title); named("sender", e.sender); put("text", words(e.text))
                } }, from, PAGE, ::length)
            } else {
                putJsonArray("apps") {
                    entries.groupingBy { it.packageName }.eachCount().entries.sortedByDescending { it.value }.forEach { (pkg, count) ->
                        addJsonObject { put("app", name(pkg)); put("package", pkg); put("notifications", count) }
                    }
                }
                if (read.notesUnavailable) put("notesUnavailable", true)
                val notes = read.notes.filter { fits(app, it.packageName) }
                put("notesTotal", notes.size)
                page("notes", notes.mapIndexed { i, note -> buildJsonObject {
                    put("n", i)
                    put("time", clock(note.fromMs).let { a -> clock(note.toMs).let { b -> if (a == b) a else "$a-$b" } })
                    put("app", name(note.packageName))
                    named("chat", note.title); put("text", words(note.text))
                } }, from, PAGE, ::length)
            }
        }
    }

    private suspend fun digests(view: String, level: DigestLevel, app: String?, query: String?, from: Int): ToolExecution {
        val stored = notices.digests(level) ?: return unreadable()
        val lines = stored.digests.flatMap { d -> d.lines.map { d to it } }
            .filter { (_, line) -> (app == null || line.apps.any { fits(app, it) }) && (query == null || line.text.contains(query, ignoreCase = true)) }
        return answer {
            put("view", view); put("stored", stored.digests.size)
            if (stored.withheldLines > 0) put("linesWithheld", stored.withheldLines)
            put("total", lines.size)
            page("items", lines.mapIndexed { i, (digest, line) -> buildJsonObject {
                put("n", i); put("period", period(level, digest))
                if (digest.partial) put("soFarAsOf", minute(digest.madeAtMs, notices.zone))
                if (digest.leftOut > 0) put("inputsLeftOut", digest.leftOut)
                put("apps", JsonArray(line.apps.map { JsonPrimitive(name(it)) }))
                put("text", words(line.text))
            } }, from, PAGE, ::length)
        }
    }

    /** A month covers the weeks that end in it, so its days are given too. */
    private fun period(level: DigestLevel, digest: DigestView): String {
        val first = LocalDate.ofEpochDay(digest.start); val last = LocalDate.ofEpochDay(digest.end)
        return when (level) {
            DigestLevel.Day -> "$first"
            DigestLevel.Week -> "$first to $last"
            DigestLevel.Month -> "${MONTH.format(last)} ($first to $last)"
        }
    }

    private fun unreadable() = failed("notices_unavailable", "The notifications could not be read right now. This does not mean that none came in; tell the user they could not be read.")
    private fun clock(atMs: Long): String = CLOCK.format(ZonedDateTime.ofInstant(Instant.ofEpochMilli(atMs), notices.zone))
    private fun length(row: JsonObject) = (row.textAt("text")!!.length - MARKS).coerceAtLeast(0)

    /** An app chooses its own name, so only letters, digits and plain marks of it are shown. */
    private fun name(pkg: String) = plain(notices.appLabel(pkg)).ifBlank { pkg }
    private fun plain(text: String) = text.replace(ODD, " ").trim().short(NAME)
    private fun fits(app: String?, pkg: String) = app == null || pkg.equals(app, ignoreCase = true) || notices.appLabel(pkg).contains(app, ignoreCase = true) ||
        plain(app).let { it.isNotEmpty() && name(pkg).contains(it, ignoreCase = true) }

    private fun words(text: String) = if (text.isBlank()) "" else NoticeTurn.untrusted(text.short(TEXT))
    private fun JsonObjectBuilder.named(key: String, text: String?) { if (!text.isNullOrBlank()) put(key, NoticeTurn.untrusted(text.short(NAME))) }

    private companion object {
        const val PAGE = 6_000
        const val TEXT = 300
        const val NAME = 80
        const val MARKS = Untrusted.OPEN.length + Untrusted.CLOSE.length + 2
        val DAYS = listOf("today", "yesterday")
        val LEVELS = mapOf("days" to DigestLevel.Day, "weeks" to DigestLevel.Week, "months" to DigestLevel.Month)
        val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        val MONTH: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM")
        val ODD = Regex("[^\\p{L}\\p{M}\\p{N}._+&-]+")
    }
}
