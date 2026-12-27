package com.shlok.ezer.core.engine.screen.tools

import com.shlok.ezer.core.engine.screen.PressKeys
import com.shlok.ezer.core.engine.screen.session.action
import com.shlok.ezer.core.engine.screen.session.lastOrSnapshot
import com.shlok.ezer.core.engine.screen.session.screen
import com.shlok.ezer.core.engine.screen.session.session
import com.shlok.ezer.core.engine.screen.session.toPx
import com.shlok.ezer.core.engine.screen.session.withPortRef
import com.shlok.ezer.core.engine.screen.sight.LOCATE_SCREEN_CHANGE
import com.shlok.ezer.core.prompt.Feedback
import com.shlok.ezer.core.safety.gate.GateTarget
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.ScreenFamily
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.Verification
import com.shlok.ezer.core.screen.vision.hamming
import com.shlok.ezer.core.tool.ArgError
import com.shlok.ezer.core.tool.Args
import com.shlok.ezer.core.tool.LOCATED_REF
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.argStr
import com.shlok.ezer.core.tool.bool
import com.shlok.ezer.core.tool.int
import com.shlok.ezer.core.tool.refExpired
import com.shlok.ezer.core.tool.str
import com.shlok.ezer.core.tool.switchHint
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

const val DESCRIBE_TAP: String =
    "Instead of ref+snapshotId: the element's visible text or accessible name, as shown on the screen. It must match exactly one element on the screen right now."
const val DESCRIBE_ROLE: String =
    "Optional with element: the element's role as shown in the element list (e.g. button, link, textbox), to tell same-named elements apart."
const val HOLD_MIN_MS: Int = 500
const val HOLD_MAX_MS: Int = 5_000
const val HOLD_DOC: String =
    " holdMs=500-5000 long-presses the target instead of tapping, for menus that open only on a long press (not with clicks=2): on the phone a control that declares its own long-press action gets that action, " +
        "otherwise it is held in place for holdMs; on a web page it is held for holdMs."
const val HOLD_ARG: String =
    "Long-press instead of tapping: how long to hold, e.g. 600-1000 for a long-press menu. Use at least 500; a shorter hold would register as an ordinary tap. Not with clicks=2."

private const val ENTER = 66

internal class Tap(f: ScreenFamily) : ActingTool(
    f, "tap", Verb.Tap, Risk.External, "Tap",
    REF_FIELDS + linkedMapOf(
        "x" to point(), "y" to point(), "target" to str("Short label of what is being tapped (coordinate taps)."), "element" to str(DESCRIBE_TAP), "role" to str(DESCRIBE_ROLE),
        "clicks" to int("1 taps once (default), 2 double-taps.", 1, 2), "holdMs" to int(HOLD_ARG, HOLD_MIN_MS, HOLD_MAX_MS),
    ), words = arrayOf("hold" to HOLD_DOC),
) {
    override val gateTarget: GateTarget get() = GateTarget.Tap

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val ref = a.ref(located = true)
        val x = a.coord("x")
        val y = a.coord("y")
        val twice = a.int("clicks", 1, 2) == 2
        val hold = a.int("holdMs", HOLD_MIN_MS, HOLD_MAX_MS)?.toLong()
        if (twice && hold != null) throw ArgError("holdMs", "use either clicks=2 or holdMs, not both")
        val target = a.str("target", max = 80)
        if (a.str("element") != null) throw ArgError("element", "could not be resolved to an element here; use ref+snapshotId")
        val screen = ctx.screen
        suspend fun at(px: Int, py: Int) = if (hold != null) screen.longPressXY(px, py, hold) else if (twice) screen.doubleTapXY(px, py) else screen.tapXY(px, py)
        if (ref == null) {
            if (ctx.session.described && target == null) throw ArgError("target", "required for a coordinate tap after ${family.tool("describe")}: say what you are tapping")
            if (x == null) throw ArgError("x", "required with y when no ref is given")
            if (y == null) throw ArgError("y", "required with x when no ref is given")
            val s = ctx.lastOrSnapshot()
            return ctx.action(at(toPx(x, s.width), toPx(y, s.height)), reportsEffect = true)
        }
        if (x != null || y != null) throw ArgError("x", "give either ref+snapshotId or x+y, not both")
        if (LOCATED_REF.matches(ref.first)) {
            val (px, py) = locatedPixel(ctx, ref.first, ref.second) ?: return refExpired(Feedback["located_stale"], "located_stale")
            val info = ctx.session.locatedInfo[ref.first]
            return ctx.action(at(px, py), reportsEffect = true).pointedAt(info?.target, info?.unverified == true)
        }
        return ctx.withPortRef(ref) { (r, s) ->
            ctx.action(if (hold != null) screen.longPressRef(r, s, hold) else if (twice) screen.doubleTapRef(r, s) else screen.tapRef(r, s), reportsEffect = true)
        }
    }

    private suspend fun ToolContext.withPortRef(ref: Pair<String, String>, act: suspend (Pair<String, String>) -> ToolExecution) = withPortRef(ref as Pair<String, String>?) { act(it!!) }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = o.argStr("target") ?: refTarget(o, r, ctx.session.lastSnapshot) ?: at(o)
}

/** [this] with what was found by sight there. */
private fun ToolExecution.pointedAt(target: String?, unverified: Boolean): ToolExecution {
    return with(buildJsonObject {
        content.forEach { (k, v) -> if (k != "hint" || !unverified) put(k, v) }
        target?.let { put("located", it) }
        if (unverified) {
            put("unverifiedPoint", true)
            put("hint", listOfNotNull(content.argStr("hint"), Feedback["located.unverified"]).joinToString(" "))
        }
    })
}

/** The pixel of something found by sight, null when the screen looks different by now. */
internal suspend fun locatedPixel(ctx: ToolContext, ref: String, snapshotId: String): Pair<Int, Int>? {
    val (at, look) = ctx.session.located.get(ref, snapshotId) ?: return null
    val screen = ctx.screen
    val png = if (screen.isProtected()) null else screen.screenshotPng()
    val ops = ctx.config.vision?.ops ?: return null
    if (png == null || hamming(ops.aHash(png), look) > LOCATE_SCREEN_CHANGE) return null
    val s = ctx.session.peek() ?: ctx.lastOrSnapshot()
    return toPx(at.x, s.width) to toPx(at.y, s.height)
}

/** What an action by ref was done on, for the log of the task. */
internal fun refTarget(o: JsonObject, r: ToolExecution, screen: ScreenSnapshot?): String? {
    r.content.argStr("located")?.let { return it }
    val ref = o.argStr("ref") ?: return null
    return screen?.elements?.firstOrNull { it.ref == ref }?.takeUnless { it.secret }?.name?.takeIf { it.isNotBlank() } ?: ref
}

private fun at(o: JsonObject) = "${o["x"]},${o["y"]}"

private val DIRECTIONS = listOf("up", "down", "left", "right")

/** Swipes between two points of the 0..999 grid. */
internal suspend fun swipeNormalized(ctx: ToolContext, x1: Int, y1: Int, x2: Int, y2: Int, ms: Long): ActionResult {
    val s = ctx.lastOrSnapshot()
    return ctx.screen.swipe(toPx(x1, s.width), toPx(y1, s.height), toPx(x2, s.width), toPx(y2, s.height), ms)
}

internal class Scroll(f: ScreenFamily) : ActingTool(
    f, "scroll", Verb.Scroll, Risk.External, "Scroll",
    linkedMapOf(
        "direction" to str("Where the content you want to see is: down = further down the page, up = further up.", DIRECTIONS), "amount" to int("How far, 1-20 (default 3).", 1, 20), "x" to point(), "y" to point(),
    ), listOf("direction"),
) {
    override val gateTarget: GateTarget get() = GateTarget.Swipe

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val direction = a.str("direction")!!.trim().lowercase().takeIf { it in DIRECTIONS } ?: throw ArgError("direction", "must be up, down, left or right")
        val amount = a.int("amount", 1, 20)
        val x = a.coord("x")
        val y = a.coord("y")
        if ((x == null) != (y == null)) throw ArgError("x", "give both x and y or neither")
        val along = direction == "up" || direction == "down"
        val r = if (along && amount == null && x == null) ctx.screen.scroll(null, null, down = direction == "down") else {
            // The finger goes the other way than the page.
            val way = (if (direction == "up" || direction == "left") 1 else -1) * min(FARTHEST, (amount ?: 3) * 100) / 2.0
            fun end(from: Int, by: Double) = (from + by).roundToInt().coerceIn(EDGE, 999 - EDGE)
            val (cx, cy) = (x ?: 500) to (y ?: 500)
            if (along) swipeNormalized(ctx, end(cx, 0.0), end(cy, -way), end(cx, 0.0), end(cy, way), SCROLL_MS) else swipeNormalized(ctx, end(cx, -way), end(cy, 0.0), end(cx, way), end(cy, 0.0), SCROLL_MS)
        }
        val done = ctx.action(r, reportsEffect = true)
        if (done.content["ok"] != JsonPrimitive(true)) return done
        val finger = when (direction) { "up" -> "down"; "down" -> "up"; "left" -> "right"; else -> "left" }
        return done.with(JsonObject(done.content + mapOf("direction" to JsonPrimitive(direction), "fingerMoved" to JsonPrimitive(finger))))
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = o.argStr("direction")

    private companion object {
        const val FARTHEST = 650
        const val EDGE = 50
        const val SCROLL_MS = 400L
    }
}

internal class Swipe(f: ScreenFamily) : ActingTool(
    f, "swipe", Verb.Swipe, Risk.External, "Swipe",
    linkedMapOf("startX" to point(), "startY" to point(), "endX" to point(), "endY" to point(), "durationMs" to int("Gesture duration 50-5000 ms (default 400).", 50, 5000)), listOf("startX", "startY", "endX", "endY"),
) {
    override val gateTarget: GateTarget get() = GateTarget.Swipe

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution =
        ctx.action(swipeNormalized(ctx, a.coord("startX")!!, a.coord("startY")!!, a.coord("endX")!!, a.coord("endY")!!, (a.int("durationMs", 50, 5000) ?: 400).toLong()), reportsEffect = true)
}

private sealed interface FieldAim {
    class Ref(val at: Pair<String, String>?) : FieldAim
    class Point(val x: Int, val y: Int, val located: String? = null, val unverified: Boolean = false) : FieldAim
    data object Stale : FieldAim
}

private val POINT_FIELDS = linkedMapOf("x" to point("Instead of a ref: the input box's point (e.g. a visibleText center), tapped before typing. "), "y" to point())

/** The input box that is meant: by ref, by its point, or the one that has the cursor. */
private suspend fun aim(a: Args, ctx: ToolContext): FieldAim {
    val ref = a.ref(located = true)
    val x = a.coord("x")
    val y = a.coord("y")
    if (ref != null && (x != null || y != null)) throw ArgError("x", "give either ref+snapshotId or x+y, not both")
    if ((x == null) != (y == null)) throw ArgError("x", "give both x and y or neither")
    if (x != null && y != null) return ctx.lastOrSnapshot().let { FieldAim.Point(toPx(x, it.width), toPx(y, it.height)) }
    if (ref == null || !LOCATED_REF.matches(ref.first)) return FieldAim.Ref(ref)
    val (px, py) = locatedPixel(ctx, ref.first, ref.second) ?: return FieldAim.Stale
    val info = ctx.session.locatedInfo[ref.first]
    return FieldAim.Point(px, py, info?.target, info?.unverified == true)
}

internal class TypeText(f: ScreenFamily) : ActingTool(
    f, "type_text", Verb.TypeText, Risk.External, "Type text",
    linkedMapOf(
        "text" to buildJsonObject { put("type", "string"); put("description", "Text to enter, 1-10000 characters."); put("minLength", 1); put("maxLength", 10_000) },
        "pressEnter" to bool("Press Enter after typing (default false)."),
    ) + REF_FIELDS + linkedMapOf(
        "element" to str("Instead of ref+snapshotId: the input field's label, accessible name or placeholder, as shown on the screen. It must match exactly one input field on the screen right now."),
        "role" to str(DESCRIBE_ROLE),
    ) + POINT_FIELDS, listOf("text"),
) {
    override val gateTarget: GateTarget get() = GateTarget.Enter

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        if (a.str("element") != null) throw ArgError("element", "could not be resolved to an input field here; use ref+snapshotId")
        val text = a.str("text", min = 0, max = 10_000)!!
        if (text.isBlank()) throw ArgError("text", "must not be blank")
        val enter = a.bool("pressEnter", false)
        return when (val at = aim(a, ctx)) {
            FieldAim.Stale -> refExpired(Feedback["located_stale"], "located_stale")
            is FieldAim.Point -> type(ctx, text, enter) { ctx.screen.typeAt(at.x, at.y, text) }.pointedAt(at.located, at.unverified)
            is FieldAim.Ref -> ctx.withPortRef(at.at) { r -> type(ctx, text, enter) { ctx.screen.typeText(r?.first, r?.second, text) } }
        }
    }

    private suspend fun type(ctx: ToolContext, text: String, enter: Boolean, write: suspend () -> ActionResult): ToolExecution {
        val r = write()
        if (r !is ActionResult.Ok) return ctx.action(r)
        val verified = r.verification
        if (verified == Verification.MISMATCH) return ToolExecution(buildJsonObject {
            put("ok", false); put("error", "action_not_applied"); put("verification", verified.wire); put("message", listOfNotNull(Feedback["type.not_applied"], r.hint).joinToString(" ")); put("recoverable", true)
        })
        // Enter in the wrong place could send something else.
        val press = enter && verified != Verification.UNKNOWN && r.appSwitched == null
        if (press) ctx.screen.pressKey(ENTER).let { if (it is ActionResult.Failed) return ctx.action(it) }
        val hint = listOfNotNull(
            r.hint,
            if (verified != Verification.UNKNOWN) null else Feedback["type.unverified"].let { if (enter && r.appSwitched == null) Feedback.format("type.unverified_enter", "unverified" to it) else it },
            r.appSwitched?.let { pkg -> switchHint(pkg, r.switchedByTarget).let { if (enter) Feedback.format("type.switched_enter", "switch" to it) else it } },
        ).joinToString(" ")
        return ToolExecution(buildJsonObject {
            put("ok", true)
            put("typed", text.length)
            put("pressedEnter", press)
            put("secret", r.secret)
            if (r.relocated) put("relocated", true)
            r.relocatedTo?.let { put("relocatedTo", it) }
            verified?.let { put("verification", it.wire) }
            if (enter && !press) put("enterSkipped", true)
            r.appSwitched?.let { put("app_switched", it) }
            if (hint.isNotEmpty()) put("hint", hint)
        }, changed = r.changed)
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = refTarget(o, r, ctx.session.lastSnapshot) ?: at(o).takeIf { "x" in o }

    override fun logTyped(o: JsonObject, r: ToolExecution): String? = o.argStr("text")?.takeIf { r.content["secret"] == JsonPrimitive(false) }?.let { "\"${it.take(LOGGED)}\"" }

    private companion object { const val LOGGED = 60 }
}

internal class ClearText(f: ScreenFamily) : ActingTool(f, "clear_text", Verb.ClearText, Risk.Write, "Clear field", REF_FIELDS + POINT_FIELDS) {
    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution = when (val at = aim(a, ctx)) {
        FieldAim.Stale -> refExpired(Feedback["located_stale"], "located_stale")
        is FieldAim.Point -> ctx.action(ctx.screen.clearAt(at.x, at.y), reportsEffect = true).pointedAt(at.located, at.unverified)
        is FieldAim.Ref -> ctx.withPortRef(at.at) { r -> ctx.action(ctx.screen.clearText(r?.first, r?.second), reportsEffect = true) }
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = refTarget(o, r, ctx.session.lastSnapshot) ?: at(o).takeIf { "x" in o }
}

internal class Back(f: ScreenFamily) : ActingTool(f, "back", Verb.Back, Risk.Write, "Back") {
    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution = ctx.action(ctx.screen.back(), reportsEffect = true)
}

internal class PressKey(f: ScreenFamily) : ActingTool(
    f, "press_key", Verb.PressKey, Risk.External, "Press key", mapOf("key" to str("One of the allowed KEYCODE_* names, or its numeric keycode string.")), listOf("key"),
    "keys" to keyNames(f).joinToString(", "),
) {
    override val gateTarget: GateTarget get() = GateTarget.Key

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val key = a.str("key")!!
        val code = PressKeys.resolve(key) ?: throw ArgError("key", "key '$key' is not allowed; allowed keys: ${keyNames(family).joinToString(", ")}")
        if (family.keys != null && code !in family.keys) throw ArgError("key", family.keysHint ?: "not allowed here")
        return ctx.action(ctx.screen.pressKey(code), reportsEffect = true)
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = o.argStr("key")
}
