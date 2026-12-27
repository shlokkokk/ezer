package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.screen.observation.Untrusted
import com.shlok.ezer.core.screen.uistate.ScreenEvent
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiTreeNode
import com.shlok.ezer.core.screen.uistate.UiWindowTree
import com.shlok.ezer.core.engine.screen.session.action
import com.shlok.ezer.core.engine.screen.session.lastOrSnapshot
import com.shlok.ezer.core.engine.screen.session.screen
import com.shlok.ezer.core.engine.screen.session.session
import com.shlok.ezer.core.engine.screen.session.toPx
import com.shlok.ezer.core.safety.gate.GateTarget
import com.shlok.ezer.core.tool.ArgError
import com.shlok.ezer.core.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.int
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.tool.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

private val CONDITIONS = listOf("appear", "disappear", "activity", "stable")
private val EVENTS = listOf("window", "content", "notification", "any")
private val EVENT_MODES = listOf("once", "watch")

internal object PhoneWait : PhoneTool(
    "phone_wait", Verb.WaitFor, Risk.Read, "Wait for screen condition",
    linkedMapOf(
        "condition" to str("appear, disappear, activity, or stable.", CONDITIONS), "value" to str("Text for appear/disappear; activity class name for activity."),
        "timeoutMs" to int("Maximum wait in milliseconds, 0-30000 (default 10000).", 0, 30_000),
    ),
    required = listOf("condition"),
) {
    override val yieldsToSteer get() = true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val condition = a.str("condition")!!.takeIf { it in CONDITIONS } ?: throw ArgError("condition", "must be appear, disappear, activity, or stable")
        val value = a.str("value", max = 200)
        if (value == null && condition != "stable") throw ArgError("value", "required")
        val met = ctx.screen.waitFor(condition, value, (a.int("timeoutMs", 0, 30_000) ?: 10_000).toLong())
        return ToolExecution(buildJsonObject {
            put("ok", met); put("met", met); put("condition", condition)
            if (!met) put("error", "timeout")
        })
    }
}

internal object PhoneEventTool : PhoneTool(
    "phone_event", Verb.PhoneEvent, Risk.Read, "Wait for screen event",
    linkedMapOf(
        "kind" to str("window, content, notification, or any.", EVENTS), "mode" to str("once returns the next event; watch collects events during the timeout.", EVENT_MODES),
        "packageName" to str("Optional package name filter."), "timeoutMs" to int("Maximum wait in milliseconds, 1-30000 (default 10000).", 1, 30_000),
        "maxEvents" to int("Maximum events in watch mode, 1-100 (default 30).", 1, 100),
    ),
    required = listOf("kind"),
) {
    override val yieldsToSteer get() = true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val kind = a.str("kind")!!.takeIf { it in EVENTS } ?: throw ArgError("kind", "must be window, content, notification, or any")
        val watch = when (a.str("mode")) { null, "once" -> false; "watch" -> true; else -> throw ArgError("mode", "must be once or watch") }
        val app = a.str("packageName", max = 200)
        val wait = (a.int("timeoutMs", 1, 30_000) ?: 10_000).toLong()
        val most = a.int("maxEvents", 1, 100) ?: 30
        if (watch) {
            val events = ctx.screen.watchEvents(kind, app, wait, most)
            return ToolExecution(buildJsonObject {
                put("ok", events.isNotEmpty()); put("count", events.size)
                put("events", JsonArray(events.map { buildJsonObject { event(it) } }))
                if (events.isEmpty()) put("error", "timeout")
            })
        }
        val event = ctx.screen.nextEvent(kind, app, wait) ?: return plain("timeout")
        return ok { event(event) }
    }

    /** Whoever wrote the notification is not the user. */
    private fun JsonObjectBuilder.event(e: ScreenEvent) {
        put("type", e.type); put("packageName", e.packageName); put("text", Untrusted.wrapWithin(e.text.orEmpty(), 2_000))
    }
}

internal object PhoneDialog : PhoneTool(
    "phone_dialog", Verb.PhoneDialog, Risk.Write, "Check for dialogs", mapOf("buttonText" to str("Optional exact visible button label to dismiss the dialog.")),
) {
    override val composite get() = true

    private class Button(val label: String, val ref: String)

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val wanted = a.str("buttonText", max = 100)?.trim()
        return ctx.session.textOnly {
            val screen = ctx.readText() ?: return@textOnly plain("read_failed")
            val dialog = dialog(screen)
            val nodes = dialog?.nodes.orEmpty().flatMap { it.all() }
            val buttons = nodes.filter { it.clickable && it.ref != null }.mapNotNull { n -> label(n)?.let { Button(it, n.ref!!) } }.distinctBy { it.ref }
            var problem = if (dialog == null && wanted != null) "dialog_not_found" else null
            var pressed: JsonObject? = null
            if (dialog != null && wanted != null) {
                val hits = buttons.filter { it.label.equals(wanted, ignoreCase = true) }
                val steps = ctx.steps()
                problem = when { hits.isEmpty() -> "button_not_found"; hits.size > 1 -> "ambiguous_button"; steps == null -> "actions_unavailable"; else -> null }
                if (problem == null) pressed = steps!!.run("phone_tap", buildJsonObject { put("ref", hits[0].ref); put("snapshotId", screen.snapshotId) })
            }
            ToolExecution(buildJsonObject {
                put("ok", problem == null && (pressed == null || pressed.flag("ok"))); put("found", dialog != null); put("snapshotId", screen.snapshotId)
                dialog?.title?.let { put("title", it) }
                dialog?.packageName?.let { put("packageName", it) }
                val said = nodes.filterNot { it.secret }.flatMap { listOfNotNull(it.text, it.description) }.filter { it.isNotBlank() }.distinct()
                put("text", if (said.isEmpty()) "" else Untrusted.wrapWithin(said.joinToString("\n"), 8_000))
                put("buttons", JsonArray(buttons.map { buildJsonObject { put("text", it.label); put("ref", it.ref) } }))
                problem?.let { put("error", it) }
                pressed?.let { put("action", it) }
            })
        }
    }

    private fun label(node: UiTreeNode): String? = listOf(node.text.takeUnless { node.secret }, node.description).firstOrNull { !it.isNullOrBlank() } ?: ScreenSearch.below(node)

    private fun dialog(screen: ScreenSnapshot): UiWindowTree? {
        val top = screen.windows.sortedByDescending { it.layer }
        return top.firstOrNull { w -> w.nodes.any { n -> n.all().any { "Dialog" in it.role } } }
            ?: top.firstOrNull { it.type == "system" && it.active && it.nodes.isNotEmpty() }
            ?: top.filter { it.type == "application" }.takeIf { it.size > 1 }?.first()
    }
}

internal object PhoneGesture : PhoneTool(
    "phone_gesture", Verb.PhoneGesture, Risk.External, "Multi-touch gesture",
    linkedMapOf(
        "paths" to buildJsonObject {
            put("type", "array"); put("minItems", 1); put("maxItems", 2)
            put("description", "One or two simultaneous finger paths. Each path is 2-32 [x,y] points in normalized 0-999 coordinates.")
            put("items", buildJsonObject {
                put("type", "array"); put("minItems", 2); put("maxItems", 32)
                put("items", buildJsonObject {
                    put("type", "array"); put("minItems", 2); put("maxItems", 2)
                    put("items", buildJsonObject { put("type", "integer"); put("minimum", 0); put("maximum", 999) })
                })
            })
        },
        "durationMs" to int("Gesture duration, 50-5000 ms (default 500).", 50, 5_000),
    ),
    required = listOf("paths"),
) {
    override val gateTarget get() = GateTarget.Gesture
    override val showsScreenAfter get() = true
    override val reportsEffect get() = true
    override val logged get() = true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val paths = a.o["paths"] as? JsonArray ?: throw ArgError("paths", "required")
        if (paths.size !in 1..2) throw ArgError("paths", "must contain 1 or 2 paths")
        val points = paths.mapIndexed { i, path ->
            if (path !is JsonArray) throw ArgError("paths[$i]", "must be an array")
            if (path.size !in 2..32) throw ArgError("paths[$i]", "must contain 2-32 points")
            path.mapIndexed { n, p ->
                val at = "paths[$i][$n]"
                val xy = (p as? JsonArray)?.takeIf { it.size == 2 }?.map { (it as? JsonPrimitive)?.doubleOrNull } ?: throw ArgError(at, "must be [x,y]")
                val (x, y) = xy
                if (x == null || y == null || x % 1 != 0.0 || y % 1 != 0.0) throw ArgError(at, "must be [x,y]")
                if (x !in 0.0..999.0 || y !in 0.0..999.0) throw ArgError(at, "coordinates must be 0-999")
                x.toInt() to y.toInt()
            }
        }
        val ms = (a.int("durationMs", 50, 5_000) ?: 500).toLong()
        val screen = ctx.lastOrSnapshot()
        return ctx.action(ctx.screen.gesture(points.map { path -> path.map { (x, y) -> toPx(x, screen.width) to toPx(y, screen.height) } }, ms), reportsEffect = true)
    }
}
