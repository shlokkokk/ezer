package com.shlok.ezer.core.screen.uistate.tools

import com.shlok.ezer.core.screen.uistate.ScreenFamily
import com.shlok.ezer.core.safety.gate.GateTarget
import com.shlok.ezer.core.prompt.Feedback
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.COORD
import com.shlok.ezer.core.engine.tool.LOCATED_REF
import com.shlok.ezer.core.tool.REF
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.SNAP
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.argStr
import com.shlok.ezer.core.tool.refExpired
import com.shlok.ezer.core.tool.int
import com.shlok.ezer.core.tool.str
import com.shlok.ezer.core.screen.uistate.toPx
import com.shlok.ezer.core.screen.uistate.DESCRIBED_ELEMENT
import com.shlok.ezer.core.screen.uistate.DESCRIBED_ROLE
import com.shlok.ezer.core.screen.vision.LOCATE_SCREEN_CHANGE
import com.shlok.ezer.core.screen.vision.hamming
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import com.shlok.ezer.core.screen.uistate.action
import com.shlok.ezer.core.screen.uistate.described
import com.shlok.ezer.core.screen.uistate.lastOrSnapshot
import com.shlok.ezer.core.screen.uistate.lastSnapshot
import com.shlok.ezer.core.screen.uistate.located
import com.shlok.ezer.core.screen.uistate.locatedInfo
import com.shlok.ezer.core.screen.uistate.screen
import com.shlok.ezer.core.screen.uistate.session
import com.shlok.ezer.core.screen.uistate.withPortRef

internal class Tap(f: ScreenFamily) : ScreenTool(f, "tap") {
    override val verb = Verb.Tap
    override val batchable = true
    override val routable = f.routable
    override val label = "Tap"
    override val risk = Risk.External
    override val gateTarget = GateTarget.Tap
    override val showsScreenAfter = true
    override val reportsEffect = true
    override val logged = true
    override val def by lazy { ToolDef(name,
        describe("hold" to HOLD_DOC),
        mapOf(
            "ref" to str(REF), "snapshotId" to str(SNAP),
            "x" to int(COORD, 0, 999), "y" to int(COORD, 0, 999),
            "target" to str("Short label of what is being tapped (coordinate taps)."),
            DESCRIBED_ELEMENT to str(DESCRIBE_TAP), DESCRIBED_ROLE to str(DESCRIBE_ROLE),
            "clicks" to int("1 taps once (default), 2 double-taps.", 1, 2),
            "holdMs" to int(HOLD_ARG, HOLD_MIN_MS, HOLD_MAX_MS),
        )) }

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val ref = a.ref(located = true)
        val x = a.coord("x"); val y = a.coord("y")
        val clicks = a.int("clicks", 1, 2) ?: 1
        val holdMs = a.int("holdMs", HOLD_MIN_MS, HOLD_MAX_MS)?.toLong()
        if (holdMs != null && clicks == 2) throw ArgError("holdMs", "use either clicks=2 or holdMs, not both")
        val target = a.str("target", max = 80)
        if (a.str(DESCRIBED_ELEMENT) != null) throw ArgError(DESCRIBED_ELEMENT, "could not be resolved to an element here; use ref+snapshotId")
        if (ref == null && ctx.described && target == null) {
            throw ArgError("target", "required for a coordinate tap after ${family.tool("describe")}: say what you are tapping")
        }
        if (ref != null) {
            if (x != null || y != null) throw ArgError("x", "give either ref+snapshotId or x+y, not both")
        } else {
            if (x == null) throw ArgError("x", "required with y when no ref is given")
            if (y == null) throw ArgError("y", "required with x when no ref is given")
        }
        val twice = clicks == 2
        if (ref != null) {
            if (LOCATED_REF.matches(ref.first)) return tapLocated(ref.first, ref.second, twice, holdMs, ctx)
            return ctx.withPortRef(ref) { r ->
                ctx.action(when {
                    holdMs != null -> ctx.screen.longPressRef(r!!.first, r.second, holdMs)
                    twice -> ctx.screen.doubleTapRef(r!!.first, r.second)
                    else -> ctx.screen.tapRef(r!!.first, r.second)
                })
            }
        }
        val s = ctx.lastOrSnapshot()
        return ctx.action(tapAt(ctx, toPx(x!!, s.width), toPx(y!!, s.height), twice, holdMs))
    }

    private suspend fun tapAt(ctx: ToolContext, x: Int, y: Int, twice: Boolean, holdMs: Long?) = when {
        holdMs != null -> ctx.screen.longPressXY(x, y, holdMs)
        twice -> ctx.screen.doubleTapXY(x, y)
        else -> ctx.screen.tapXY(x, y)
    }

    
    private suspend fun tapLocated(ref: String, snapshotId: String, twice: Boolean, holdMs: Long?, ctx: ToolContext): ToolExecution {
        val (x, y) = locatedPixel(ctx, ref, snapshotId) ?: return refExpired(Feedback["located_stale"], "located_stale")
        val info = ctx.locatedInfo[ref]
        val target = info?.target
        val r = ctx.action(tapAt(ctx, x, y, twice, holdMs))
        if (target == null || r.content["ok"] != JsonPrimitive(true)) return r
        val hint = listOfNotNull(Feedback["located.unverified"].takeIf { info.unverified }, (r.content["hint"] as? JsonPrimitive)?.content)
        val extra = mapOf("located" to JsonPrimitive(target)) +
            (if (info.unverified) mapOf("unverifiedPoint" to JsonPrimitive(true)) else emptyMap()) +
            (if (hint.isNotEmpty()) mapOf("hint" to JsonPrimitive(hint.joinToString(" "))) else emptyMap())
        return ToolExecution(JsonObject(r.content + extra), changed = r.changed)
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String =
        refTarget(o, r, ctx.lastSnapshot) ?: o.argStr("target") ?: "${o["x"]},${o["y"]}"
}

internal suspend fun locatedPixel(ctx: ToolContext, ref: String, snapshotId: String): Pair<Int, Int>? {
    val (p, hash) = ctx.located.get(ref, snapshotId) ?: return null
    val screen = ctx.screen
    val png = if (screen.isProtected()) null else screen.screenshotPng()
    if (png == null || hamming(ctx.config.vision!!.ops.aHash(png), hash) > LOCATE_SCREEN_CHANGE) return null
    val s = ctx.session.peek() ?: ctx.lastOrSnapshot()
    return toPx(p.x, s.width) to toPx(p.y, s.height)
}

internal fun refTarget(o: JsonObject, r: ToolExecution, last: ScreenSnapshot?): String? = o.argStr("ref")?.let { ref ->
    (r.content["located"] as? JsonPrimitive)?.content
        ?: last?.elements?.firstOrNull { it.ref == ref }?.name?.takeIf(String::isNotBlank) ?: ref
}

internal const val DESCRIBE_TAP = "Instead of ref+snapshotId: the element's visible text or accessible name, as shown on the screen. It must match exactly one element on the screen right now."
internal const val DESCRIBE_ROLE = "Optional with element: the element's role as shown in the element list (e.g. button, link, textbox), to tell same-named elements apart."

internal const val HOLD_MIN_MS = 500
internal const val HOLD_MAX_MS = 5000

internal const val HOLD_DOC = " holdMs=500-5000 long-presses the target instead of tapping, for menus that open only on a long press (not with clicks=2): on the phone a control that declares its own long-press action gets that action, otherwise it is held in place for holdMs; on a web page it is held for holdMs."

internal const val HOLD_ARG = "Long-press instead of tapping: how long to hold, e.g. 600-1000 for a long-press menu. Use at least 500; a shorter hold would register as an ordinary tap. Not with clicks=2."
