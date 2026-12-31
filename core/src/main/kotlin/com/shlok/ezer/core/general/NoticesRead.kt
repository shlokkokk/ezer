package com.shlok.ezer.core.general

import com.shlok.ezer.core.engine.agent.talk.NoticeTurn
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.proactive.DigestLevel
import com.shlok.ezer.core.engine.proactive.DigestNote
import com.shlok.ezer.core.engine.proactive.DigestView
import com.shlok.ezer.core.engine.proactive.DigestViewLine
import com.shlok.ezer.core.engine.proactive.NoticeEntry
import com.shlok.ezer.core.engine.proactive.NoticeFilter
import com.shlok.ezer.core.engine.proactive.NoticeSource
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Concurrency
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.int
import com.shlok.ezer.core.tool.okObj
import com.shlok.ezer.core.tool.str
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

const val NOTICES_READ = "notices_read"

internal object NoticesRead : AgentTool {
    
    const val PAGE_CHARS = 6_000
    
    private const val TEXT_CHARS = 300
    private const val NAME_CHARS = 80
    private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ENGLISH)

    override val verb = Verb.NoticesRead
    override val risk = Risk.Read
    override val concurrency = Concurrency.ParallelSafe
    override val def = ToolDef(NOTICES_READ,
        Prompts.tool(NOTICES_READ, "page" to PAGE_CHARS),
        mapOf(
            "day" to str("summary and messages views only. Which day: today (default) or yesterday.", listOf("today", "yesterday")),
            "view" to str("summary (default): counts per app and the notes already written about that day. messages: the notification text itself, oldest first. " +
                "days, weeks, months: the daily, weekly or monthly digests Ezer has stored, newest first.", listOf("summary", "messages", "days", "weeks", "months")),
            "app" to str("Only this app: its name or package as listed by a summary call. Leave out for all apps."),
            "query" to str("Not for summary. Keep only items whose chat name, sender or text contains this exact piece of text (one name or phrase, not a list of keywords)."),
            "offset" to int("Item to start from, taken from nextOffset of the previous call with the same day and view (default 0).", 0),
        ), emptyList())

    override fun available(ctx: ToolContext): Boolean {
        val spec = ctx.config.runSpec
        return ctx.config.notices != null && (spec == null || (spec.provenance.origin == RunOrigin.Ui && !spec.readOnly))
    }

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val source = ctx.config.notices!!
        val zone = source.zone
        val yesterday = a.str("day") == "yesterday"
        val viewName = a.str("view")
        val messages = viewName == "messages"
        val app = a.str("app", max = 200)?.trim()?.takeIf { it.isNotEmpty() }
        val query = a.str("query", max = 200)?.trim()?.takeIf { it.isNotEmpty() }
        val offset = a.int("offset", 0, Int.MAX_VALUE) ?: 0
        LEVELS[viewName]?.let { return digests(source, viewName!!, it, app, query, offset) }

        val day = Instant.ofEpochMilli(source.now()).atZone(zone).toLocalDate().let { if (yesterday) it.minusDays(1) else it }
        val from = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val to = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val view = source.read(from, to) ?: return fail("notices_unavailable",
            "The notification record could not be read just now (it may have just been turned off, or the store is busy). This does not mean nothing came in: tell the user it could not be read.")
        fun label(pkg: String) = NoticeFilter.appName(source.appLabel(pkg), pkg)
        fun wanted(pkg: String) = app == null || pkg.equals(app, ignoreCase = true) || source.appLabel(pkg).contains(app, ignoreCase = true) || NoticeFilter.appName(app).let { it.isNotEmpty() && label(pkg).contains(it, ignoreCase = true) }
        fun time(ms: Long) = TIME.format(Instant.ofEpochMilli(ms).atZone(zone))
        val entries = view.entries.filter { wanted(it.packageName) }

        return ToolExecution(okObj {
            put("day", if (yesterday) "yesterday" else "today")
            put("recordedSince", STAMP.format(Instant.ofEpochMilli(view.sinceMs).atZone(zone)))
            if (view.sinceMs > from) put("incomplete", true)
            if (view.withheldApps > 0) put("appsWithheld", view.withheldApps)
            if (!messages) {
                put("apps", JsonArray(entries.groupBy { it.packageName }.map { (pkg, list) ->
                    buildJsonObject { put("app", label(pkg)); put("package", pkg); put("notifications", list.size) }
                }))
                val notes = view.notes.filter { wanted(it.packageName) }
                val page = ArrayList<DigestNote>()
                var chars = 0
                for (n in notes.drop(offset)) {
                    val size = n.text.length.coerceAtMost(TEXT_CHARS) + (n.title?.length ?: 0).coerceAtMost(NAME_CHARS)
                    if (page.isNotEmpty() && chars + size > PAGE_CHARS) break
                    page += n
                    chars += size
                }
                if (view.notesUnavailable) put("notesUnavailable", true)
                put("notesTotal", notes.size)
                put("notes", JsonArray(page.mapIndexed { i, n ->
                    buildJsonObject {
                        put("n", offset + i)
                        put("time", time(n.fromMs).let { f -> time(n.toMs).let { t -> if (t == f) f else "$f-$t" } })
                        put("app", label(n.packageName))
                        n.title?.takeIf(String::isNotBlank)?.let { put("chat", untrusted(it, NAME_CHARS)) }
                        put("text", untrusted(n.text, TEXT_CHARS))
                    }
                }))
                val next = offset + page.size
                if (next < notes.size) put("nextOffset", next)
            } else {
                val hits = if (query == null) entries else entries.filter { e -> listOfNotNull(e.title, e.sender, e.text).any { it.contains(query, ignoreCase = true) } }
                val page = ArrayList<NoticeEntry>()
                var chars = 0
                for (e in hits.drop(offset)) {
                    val size = e.text.length.coerceAtMost(TEXT_CHARS) + e.title.length.coerceAtMost(NAME_CHARS)
                    if (page.isNotEmpty() && chars + size > PAGE_CHARS) break
                    page += e
                    chars += size
                }
                put("total", hits.size)
                put("items", JsonArray(page.mapIndexed { i, e ->
                    buildJsonObject {
                        put("n", offset + i)
                        put("time", time(e.atMs))
                        put("app", label(e.packageName))
                        e.group?.let { put("kind", if (it) "group chat" else "private chat") }
                        if (e.title.isNotBlank()) put("chat", untrusted(e.title, NAME_CHARS))
                        e.sender?.takeIf(String::isNotBlank)?.let { put("sender", untrusted(it, NAME_CHARS)) }
                        put("text", untrusted(e.text, TEXT_CHARS))
                    }
                }))
                val next = offset + page.size
                if (next < hits.size) put("nextOffset", next)
            }
        })
    }

    private val LEVELS = mapOf("days" to DigestLevel.Day, "weeks" to DigestLevel.Week, "months" to DigestLevel.Month)
    private val DAY = DateTimeFormatter.ISO_LOCAL_DATE
    private val MONTH = DateTimeFormatter.ofPattern("yyyy-MM", Locale.ENGLISH)

    
    private suspend fun digests(source: NoticeSource, viewName: String, level: DigestLevel, app: String?, query: String?, offset: Int): ToolExecution {
        val got = source.digests(level) ?: return fail("notices_unavailable",
            "The stored digests could not be read just now (they may have just been turned off, or the store is busy). This does not mean there are none: tell the user they could not be read.")
        val zone = source.zone
        fun label(pkg: String) = NoticeFilter.appName(source.appLabel(pkg), pkg)
        fun wanted(pkg: String) = app == null || pkg.equals(app, ignoreCase = true) || source.appLabel(pkg).contains(app, ignoreCase = true) || NoticeFilter.appName(app).let { it.isNotEmpty() && label(pkg).contains(it, ignoreCase = true) }
        fun date(day: Long) = DAY.format(LocalDate.ofEpochDay(day))
        fun period(d: DigestView) = when (level) {
            DigestLevel.Day -> date(d.start)
            DigestLevel.Week -> "${date(d.start)} to ${date(d.end)}"
            DigestLevel.Month -> "${MONTH.format(LocalDate.ofEpochDay(d.end))} (${date(d.start)} to ${date(d.end)})"
        }
        val hits = got.digests.flatMap { d ->
            d.lines.filter { l -> (app == null || l.apps.any(::wanted)) && (query == null || l.text.contains(query, ignoreCase = true)) }.map { d to it }
        }
        val page = ArrayList<Pair<DigestView, DigestViewLine>>()
        var chars = 0
        for (h in hits.drop(offset)) {
            val size = h.second.text.length.coerceAtMost(TEXT_CHARS)
            if (page.isNotEmpty() && chars + size > PAGE_CHARS) break
            page += h
            chars += size
        }
        return ToolExecution(okObj {
            put("view", viewName)
            put("stored", got.digests.size)
            if (got.withheldLines > 0) put("linesWithheld", got.withheldLines)
            put("total", hits.size)
            put("items", JsonArray(page.mapIndexed { i, (d, l) ->
                buildJsonObject {
                    put("n", offset + i)
                    put("period", period(d))
                    if (d.partial) put("soFarAsOf", STAMP.format(Instant.ofEpochMilli(d.madeAtMs).atZone(zone)))
                    if (d.leftOut > 0) put("inputsLeftOut", d.leftOut)
                    put("apps", JsonArray(l.apps.map { JsonPrimitive(label(it)) }))
                    put("text", untrusted(l.text, TEXT_CHARS))
                }
            }))
            val next = offset + page.size
            if (next < hits.size) put("nextOffset", next)
        })
    }

    private fun untrusted(s: String, max: Int): String = NoticeTurn.untrusted(if (s.length <= max) s else s.takeWhole(max - 1) + "…")
}
