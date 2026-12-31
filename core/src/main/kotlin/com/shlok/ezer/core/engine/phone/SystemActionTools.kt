package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.SystemAction
import com.shlok.ezer.core.screen.uistate.SystemActionResult
import com.shlok.ezer.core.engine.screen.session.action
import com.shlok.ezer.core.engine.screen.session.screen
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Entry
import com.shlok.ezer.core.engine.tool.EvidenceLog
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.bool
import com.shlok.ezer.core.tool.failCode
import com.shlok.ezer.core.tool.int
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.tool.str
import java.time.ZoneId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** In the order in which Android counts them, from 1. */
private val WEEKDAYS = listOf("SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT")

/** What an app was asked for, with who took it. [hint]: what to do next, unless the app opened a screen instead of doing it. */
private fun ToolContext.told(res: SystemActionResult, silent: Boolean, hint: String?, requested: JsonObject?, more: JsonObjectBuilder.() -> Unit = {}): ToolExecution {
    val done = action(res.result)
    if (res.result !is ActionResult.Ok) return done
    val opened = silent && res.showing
    if (!silent || opened) appOpened = true
    val answer = done.with(content = JsonObject(done.content + buildJsonObject {
        res.handledBy?.let { put("handledBy", it) }
        if (res.showing) put("screenOpened", true)
        requested?.let { put("requested", it) }
        more()
    }))
    return (if (opened) Feedback["system_action.screen_opened"] else hint)?.let(answer::hinting) ?: answer
}

private fun fact(r: ToolExecution, text: () -> String): List<Observation> = if (r.worked) listOf(Observation(ObsKind.Fact, text(), source = PHONE)) else emptyList()
private fun ToolExecution.clock() = content.text("handledBy") ?: "the clock app"

internal object SetAlarm : PhoneTool(
    "phone_set_alarm", Verb.SetAlarm, Risk.Write, "Set alarm",
    linkedMapOf(
        "hour" to int("Hour of day, 0-23 (24-hour clock).", 0, 23), "minute" to int("Minute, 0-59.", 0, 59), "label" to str("Optional label shown with the alarm."),
        "days" to buildJsonObject {
            put("type", "array"); put("description", "Optional repeat days: MON, TUE, WED, THU, FRI, SAT, SUN. Omit for a one-time alarm."); put("maxItems", 7)
            put("items", buildJsonObject { put("type", "string") })
        },
        "vibrate" to bool("Optional: vibrate when it rings."),
    ),
    required = listOf("hour", "minute"),
) {
    override val entry get() = Entry.Alone
    override val logged get() = true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val hour = a.int("hour", 0, 23)!!
        val minute = a.int("minute", 0, 59)!!
        val days = a.strList("days", 1, 7).orEmpty().map { d ->
            WEEKDAYS.indexOf(d.trim().uppercase().take(3)).takeIf { it >= 0 } ?: throw ArgError("days", "items must be MON, TUE, WED, THU, FRI, SAT or SUN")
        }.distinct()
        val label = a.str("label", max = 100)
        val vibrate = if (a.o.given("vibrate")) a.bool("vibrate", false) else null
        val res = ctx.screen.systemAction(SystemAction.SetAlarm(hour, minute, label, days.map { it + 1 }, vibrate))
        val check = AlarmCheck.of(hour, minute, res, days = days.map { it + 1 })
        val next = res.nextAlarmAfter?.let(CalendarTime::local)
        return ctx.told(
            res, silent = true,
            hint = when (check) {
                AlarmCheck.Status.VERIFIED -> null
                AlarmCheck.Status.EARLIER_FIRST -> Feedback.format("alarm.earlier_first", "next" to next!!)
                else -> Feedback["alarm.unconfirmed"]
            },
            requested = buildJsonObject {
                put("time", time(hour, minute))
                label?.let { put("label", it) }
                if (days.isNotEmpty()) put("days", JsonArray(days.map { JsonPrimitive(WEEKDAYS[it]) }))
            },
        ) {
            put("check", check.wire)
            next?.let { put("nextAlarm", it) }
        }
    }

    private fun time(hour: Int, minute: Int) = "%02d:%02d".format(java.util.Locale.ROOT, hour, minute)

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = (r.content["requested"] as? JsonObject)?.text("time")

    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> = fact(r) {
        val seen = if (r.content.text("check") == AlarmCheck.Status.VERIFIED.wire) ", and the system reports it as the next alarm" else ", but the system did not report it (unverified)"
        "$name handed a ${(r.content["requested"] as? JsonObject)?.text("time")} alarm to ${r.clock()}$seen"
    }
}

internal object SetTimer : PhoneTool(
    "phone_set_timer", Verb.SetTimer, Risk.Write, "Set timer",
    linkedMapOf("seconds" to int("Length of the timer in seconds, 1-86400.", 1, 86_400), "label" to str("Optional label shown with the timer.")), required = listOf("seconds"),
) {
    override val entry get() = Entry.Alone
    override val logged get() = true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val seconds = a.int("seconds", 1, 86_400)!!
        val label = a.str("label", max = 100)
        val res = ctx.screen.systemAction(SystemAction.SetTimer(seconds, label))
        return ctx.told(res, silent = true, hint = null, requested = buildJsonObject { put("seconds", seconds); label?.let { put("label", it) } })
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = o.text("seconds")?.let { "$it s" }
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> = fact(r) { "$name handed a ${o.text("seconds")} s timer to ${r.clock()}" }
}

internal object ShowAlarms : PhoneTool("phone_show_alarms", Verb.ShowAlarms, Risk.Write, "Show alarms") {
    /** Offered from the start, beside the tool that sets one: otherwise that is the only thing with alarms a task can see. */
    override val entry get() = Entry.Opens
    override val showsScreenAfter get() = true
    override val logged get() = true
    /** Says when the next alarm rings, so that nobody has to set one to find out. */
    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val res = ctx.screen.systemAction(SystemAction.ShowAlarms)
        return ctx.told(res, silent = false, hint = Feedback["alarms.opened"], requested = null) {
            if (res.alarmReadable) put("nextAlarm", res.nextAlarmAfter?.let(CalendarTime::local) ?: "none")
        }
    }
    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = r.content.text("handledBy")
}

private val EVENT_FIELDS = linkedMapOf(
    "title" to str("Event title."), "start" to str("Start as local date-time yyyy-MM-ddTHH:mm (e.g. 2026-11-02T14:30), or a date yyyy-MM-dd with allDay=true."),
    "end" to str("Optional end, same format as start. Defaults to one hour after start (one day for all-day events)."), "allDay" to bool("All-day event (default false)."),
    "location" to str("Optional location."), "description" to str("Optional notes."),
)
private val EVENT_NEEDS = listOf("title", "start")

private fun event(a: Args, utcAllDay: Boolean): SystemAction.AddCalendarEvent {
    val zone = ZoneId.systemDefault()
    val allDay = a.bool("allDay", false)
    val begin = CalendarTime.parse(a.str("start")!!, allDay, zone, utcAllDay) ?: throw ArgError("start", "must look like 2026-11-02T14:30 (or 2026-11-02 with allDay=true)")
    val end = a.str("end")?.let { CalendarTime.parse(it, allDay, zone, utcAllDay) ?: throw ArgError("end", "must use the same format as start") } ?: CalendarTime.defaultEnd(begin, allDay)
    if (end < begin) throw ArgError("end", "must not be before start")
    return SystemAction.AddCalendarEvent(a.str("title", max = 200)!!, begin, end, allDay, a.str("location", max = 200), a.str("description", max = 2_000))
}

internal object AddCalendarEvent : PhoneTool(
    "phone_add_calendar_event", Verb.AddCalendarEvent, Risk.Write, "Add calendar event", EVENT_FIELDS, EVENT_NEEDS,
) {
    override val entry get() = Entry.Opens
    override val showsScreenAfter get() = true
    override val logged get() = true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val event = event(a, utcAllDay = false)
        return ctx.told(ctx.screen.systemAction(event), silent = false, hint = Feedback["calendar.opened"], requested = buildJsonObject {
            put("title", event.title); put("start", CalendarTime.local(event.beginMs)); put("end", CalendarTime.local(event.endMs!!))
            if (event.allDay) put("allDay", true)
        })
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = o.text("title")
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> = r.content.text("handledBy")?.let { app -> fact(r) { "$name opened a new event page in $app (not saved yet)" } }.orEmpty()
}

internal object BulkAddCalendarEvents : PhoneTool(
    "phone_calendar_bulk_insert", Verb.BulkAddCalendarEvents, Risk.Write, "Add calendar events in bulk",
    mapOf("events" to buildJsonObject {
        put("type", "array"); put("description", "Events to insert, 1-100 items. All items are validated before anything is written."); put("minItems", 1); put("maxItems", MAX_EVENTS)
        put("items", buildJsonObject {
            put("type", "object"); put("properties", JsonObject(EVENT_FIELDS)); put("required", JsonArray(EVENT_NEEDS.map(::JsonPrimitive))); put("additionalProperties", false)
        })
    }),
    required = listOf("events"),
) {
    override val entry get() = Entry.Alone
    override val offScreen get() = true
    override val logged get() = true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val given = a.o["events"] as? JsonArray ?: throw ArgError("events", "must be an array")
        if (given.size !in 1..MAX_EVENTS) throw ArgError("events", "must have 1-$MAX_EVENTS items")
        val events = given.mapIndexed { i, e ->
            if (e !is JsonObject) throw ArgError("events[$i]", "must be an object")
            try { event(Args(AddCalendarEvent.def, e), utcAllDay = true) } catch (wrong: ArgError) { throw ArgError("events[$i]", wrong.message ?: "invalid event") }
        }
        val res = ctx.screen.bulkCalendarInsert(events)
        if (res.result !is ActionResult.Ok) return ctx.action(res.result)
        val ids = res.eventUris.mapNotNull { u -> u.takeIf { it.startsWith("content://") }?.substringAfterLast('/')?.toLongOrNull()?.takeIf { it > 0 } }.distinct()
        if (ids.size != events.size || res.eventUris.size != events.size) return failCode("calendar_write_unconfirmed")
        val done = ctx.action(res.result)
        return done.with(content = JsonObject(done.content + buildJsonObject { put("inserted", ids.size); put("eventIds", buildJsonArray { ids.forEach { add(JsonPrimitive(it.toString())) } }) }))
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = "${(o["events"] as? JsonArray)?.size ?: 0} events" + o.list("events").firstOrNull()?.text("title")?.let { " · $it" }.orEmpty()
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> = fact(r) { "The calendar provider confirmed saving ${r.content.text("inserted")} events" }
}

private const val MAX_EVENTS = 100
