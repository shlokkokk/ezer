package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.engine.run.SKIPPED_FOR_NEW_MESSAGE
import com.shlok.ezer.core.engine.run.waitOrSteer
import com.shlok.ezer.core.engine.screen.session.screen
import com.shlok.ezer.core.engine.screen.session.session
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** The description of one step, for this tool and for [DoEach]. */
internal fun stepSchema(operations: List<String>, leaveOut: Set<String> = emptySet()): JsonObject = buildJsonObject {
    put("type", "object")
    put("properties", buildJsonObject {
        put("op", buildJsonObject { put("type", "string"); put("enum", JsonArray(operations.map(::JsonPrimitive))) })
        for ((type, names) in STEP_FIELDS) for (name in names) if (name !in leaveOut) put(name, buildJsonObject { put("type", type) })
    })
    put("required", buildJsonArray { add(JsonPrimitive("op")) })
    put("additionalProperties", false)
}

private val STEP_FIELDS = listOf(
    "string" to listOf("targetText", "resourceId", "role", "text", "packageName", "direction", "whenText", "key"),
    "integer" to listOf("x", "y", "amount", "timeoutMs", "startX", "startY", "endX", "endY", "durationMs"),
    "boolean" to listOf("present", "pressEnter", "cold"),
)

/** Several steps in one call. Each goes through the tool that does it alone, with all of that tool's checks. */
internal object PhoneRun : PhoneTool(
    "phone_run", Verb.PhoneRun, Risk.Write, "Several phone actions",
    mapOf("commands" to buildJsonObject {
        put("type", "array"); put("minItems", 1); put("maxItems", MAX_STEPS)
        put("description", "Ordered commands. Each target is found again on the current screen before acting.")
        put("items", stepSchema(OPERATIONS))
    }),
    required = listOf("commands"),
) {
    override val composite get() = true

    /** Ends the run. [ran]: the step was carried out. [worked]: it did what it should, but the next one may not find what it was made for. */
    private class Stop(val why: String, val ran: Boolean = false, val worked: Boolean = false)

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val commands = (a.o["commands"] as? JsonArray ?: throw ArgError("commands", "must be an array")).also { if (it.size !in 1..MAX_STEPS) throw ArgError("commands", "must have 1-$MAX_STEPS items") }
            .mapIndexed { i, c -> check(i, c as? JsonObject ?: throw ArgError("commands[$i]", "must be an object")) }
        val steps = ctx.steps() ?: return plain("actions_unavailable")
        return ctx.session.textOnly { run(commands, steps, ctx) }
    }

    private suspend fun run(commands: List<JsonObject>, steps: Steps, ctx: ToolContext): ToolExecution {
        val rows = ArrayList<JsonObject>()
        var why: String? = null
        for ((i, c) in commands.withIndex()) {
            val stop = step(c, steps, ctx)
            rows += buildJsonObject {
                put("n", i + 1); put("op", c.text("op")); put("ok", stop == null || stop.worked)
                if (stop != null && !stop.worked) { if (!stop.ran) put("executed", false); put("error", stop.why) }
            }
            if (stop != null) { why = stop.why; break }
        }
        val screen = steps.run("phone_list_elements")
        if (why == null && !screen.flag("ok")) why = "final_read_failed"
        return ToolExecution(buildJsonObject {
            put("ok", why == null)
            if (why != null) { put("error", "phone_run_stopped"); put("reason", why); put("recoverable", true) }
            put("completed", rows.count { it.flag("ok") }); put("total", commands.size)
            put("steps", JsonArray(rows))
            if (screen.flag("ok")) put("screen", screen)
        })
    }

    private suspend fun step(c: JsonObject, steps: Steps, ctx: ToolContext): Stop? {
        val op = c.text("op")
        c.text("whenText")?.let { if (!shows(ctx, it)) return Stop("condition_unmet") }
        if (op == "wait" || op == "assert") return await(c, ctx, if (op == "assert") 0 else c.whole("timeoutMs") ?: DEFAULT_WAIT_MS)
        var target = emptyMap<String, JsonPrimitive>()
        if (op == "tap" || (op == "type" || op == "clear") && TARGET.any { it in c }) {
            val (found, stop) = target(c, steps, typing = op != "tap")
            if (stop != null) return stop
            target = found
        }
        val (tool, args) = call(op!!, c, target)
        val done = steps.run(tool, args)
        return when {
            !done.flag("ok") -> Stop(done.text("error") ?: "failed", ran = true)
            done.given("app_switched") -> Stop("app_switched", worked = true)
            done.given("opened") -> Stop("opened_elsewhere", worked = true)
            done.given("captureError") -> Stop("display_capture_unavailable", worked = true)
            done.given("imageReason") -> Stop("screen_needs_review", worked = true)
            else -> null
        }
    }

    private fun call(op: String, c: JsonObject, target: Map<String, JsonPrimitive>): Pair<String, JsonObject> {
        fun some(vararg names: String) = names.mapNotNull { n -> c[n]?.takeIf { c.given(n) }?.let { n to it } }.toMap()
        return when (op) {
            "launch" -> "phone_launch_app" to JsonObject(mapOf("package" to c.getValue("packageName")) + some("cold"))
            "tap" -> "phone_tap" to JsonObject(target)
            "type" -> "phone_type_text" to JsonObject(some("text", "pressEnter") + target)
            "clear" -> "phone_clear_text" to JsonObject(target)
            "scroll" -> "phone_scroll" to JsonObject(some("direction") + ("amount" to JsonPrimitive(3)) + some("amount", "x", "y"))
            "swipe" -> "phone_swipe" to JsonObject(some("startX", "startY", "endX", "endY", "durationMs"))
            "key" -> "phone_press_key" to JsonObject(some("key"))
            "back" -> "phone_back" to JsonObject(emptyMap())
            else -> "phone_list_elements" to JsonObject(emptyMap())
        }
    }

    /** Where the target is now. Anything that could mean two elements ends the run. */
    private suspend fun target(c: JsonObject, steps: Steps, typing: Boolean): Pair<Map<String, JsonPrimitive>, Stop?> {
        if (c.given("ref") && c.given("snapshotId")) return mapOf("ref" to JsonPrimitive(c.text("ref")), "snapshotId" to JsonPrimitive(c.text("snapshotId"))) to null
        val wanted = c.text("targetText")
        if (wanted == null && c.text("resourceId") == null && c.text("role") == null) {
            val x = c.whole("x"); val y = c.whole("y")
            if (x == null || y == null) return emptyMap<String, JsonPrimitive>() to Stop("target_required")
            return mapOf("x" to JsonPrimitive(x), "y" to JsonPrimitive(y)) to null
        }
        val answer = steps.run("phone_query", buildJsonObject {
            wanted?.let { put("text", it) }
            c.text("resourceId")?.let { put("resourceId", it) }
            c.text("role")?.let { put("role", it) }
            put("limit", 100)
        })
        fun no(why: String) = emptyMap<String, JsonPrimitive>() to Stop(why)
        if (!answer.flag("ok")) return no(answer.text("error") ?: "query_failed")
        if (answer.flag("truncated")) return no("ambiguous_target")
        val snapshot = answer.text("snapshotId") ?: return no("no_snapshot")
        fun ref(m: JsonObject) = if (typing) m.text("editRef") ?: m.text("ref") else m.text("actionRef") ?: m.text("ref")
        val usable = answer.list("matches").filter { it["enabled"] != JsonPrimitive(false) && ref(it) != null }
        val named = usable.filter { wanted != null && it.text("name").equals(wanted, ignoreCase = true) }.ifEmpty { usable }
        val fitting = named.filter { it.flag(if (typing) "editable" else "clickable") }.ifEmpty { named }
        val refs = fitting.mapNotNull(::ref).distinct()
        return when (refs.size) {
            0 -> no("target_not_found")
            1 -> mapOf("ref" to JsonPrimitive(refs[0]), "snapshotId" to JsonPrimitive(snapshot)) to null
            else -> no("ambiguous_target")
        }
    }

    private suspend fun await(c: JsonObject, ctx: ToolContext, timeoutMs: Int): Stop? {
        val text = c.text("text") ?: c.text("targetText")!!
        val present = c.boolean("present") ?: true
        val met = waitOrSteer { shows(ctx, text, whenUnread = !present) == present || timeoutMs > 0 && ctx.screen.waitFor(if (present) "appear" else "disappear", text, timeoutMs.toLong()) }
        return if (met == null) Stop(SKIPPED_FOR_NEW_MESSAGE) else if (met) null else Stop("condition_unmet", ran = true)
    }

    /** A screen that cannot be read says neither that the text is there nor that it is gone. */
    private suspend fun shows(ctx: ToolContext, text: String, whenUnread: Boolean = false): Boolean {
        val screen = ctx.session.peek() ?: return whenUnread
        return ScreenSearch.find(screen, ScreenSearch.Query(text = text), 1)["total"] != JsonPrimitive(0)
    }

    /** Before anything is done, so that a mistake in the last step does not leave half of the work behind. */
    private fun check(i: Int, c: JsonObject): JsonObject {
        fun bad(field: String, message: String): Nothing = throw ArgError("commands[$i].$field", message)
        fun need(field: String) { if (c.text(field).isNullOrBlank()) bad(field, "required") }
        val op = c.text("op") ?: bad("op", "required")
        if (op !in OPERATIONS) bad("op", "unknown operation")
        when (op) {
            "launch" -> need("packageName")
            "type" -> if (c.text("text").isNullOrEmpty()) bad("text", "required")
            "key" -> need("key")
            "wait", "assert" -> if (c.text("text").isNullOrBlank() && c.text("targetText").isNullOrBlank()) bad("targetText", "required")
            "scroll" -> { need("direction"); if (c.text("direction") !in WAYS) bad("direction", "invalid") }
            "swipe" -> if (listOf("startX", "startY", "endX", "endY").any { c.whole(it) !in 0..999 }) throw ArgError("commands[$i]", "swipe coordinates must be 0-999")
        }
        if (op == "scroll" && c.given("amount") && c.whole("amount") !in 1..20) bad("amount", "must be 1-20")
        if (op == "wait" && c.given("timeoutMs") && c.whole("timeoutMs") !in 0..MAX_WAIT_MS) bad("timeoutMs", "must be 0-$MAX_WAIT_MS")
        return c
    }

    private fun JsonObject.boolean(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

    private const val DEFAULT_WAIT_MS = 5_000
    private const val MAX_WAIT_MS = 10_000
    private val TARGET = listOf("ref", "targetText", "resourceId", "role", "x", "y")
    private val WAYS = listOf("up", "down", "left", "right")
}

internal const val MAX_STEPS = 30
internal val OPERATIONS = listOf("launch", "tap", "type", "clear", "scroll", "swipe", "key", "back", "wait", "assert", "observe")
