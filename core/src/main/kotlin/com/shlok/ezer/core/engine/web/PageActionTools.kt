package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.prompt.Feedback
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.GateTarget
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.screen.uistate.CdpKeys
import com.shlok.ezer.core.screen.uistate.KeyCombo
import com.shlok.ezer.core.screen.uistate.KeyModifier
import com.shlok.ezer.core.engine.screen.Resolved
import com.shlok.ezer.core.engine.screen.session.action
import com.shlok.ezer.core.engine.screen.session.lastOrSnapshot
import com.shlok.ezer.core.engine.screen.tools.refTarget
import com.shlok.ezer.core.engine.screen.session.session
import com.shlok.ezer.core.engine.screen.session.toPx
import com.shlok.ezer.core.engine.screen.session.withPortRef
import com.shlok.ezer.core.tool.ArgError
import com.shlok.ezer.core.tool.Args
import com.shlok.ezer.core.tool.PAGE_REF_RE
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.argStr
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.int
import com.shlok.ezer.core.tool.refExpired
import com.shlok.ezer.core.tool.str
import com.shlok.ezer.core.workspace.WorkspacePathCheck
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

internal object UploadTool : WebTool(
    "web_upload", Verb.Upload, Risk.External, "Upload file",
    linkedMapOf(
        "ref" to str("ref of the file input (role file) or of the page's own button for choosing files, from the latest web_observe/web_list_elements."),
        "snapshotId" to str("snapshotId of that web_observe/web_list_elements result."),
        "paths" to buildJsonObject {
            put("type", "array"); put("description", "1-$UPLOAD_MAX_FILES workspace paths, e.g. /workspace/inbox/photo.jpg.")
            put("minItems", 1); put("maxItems", UPLOAD_MAX_FILES); putJsonObject("items") { put("type", "string") }
        },
    ), listOf("ref", "snapshotId", "paths"), listOf("max_files" to UPLOAD_MAX_FILES, "workspace" to WORKSPACE_PREFIX),
) {
    override val gateTarget get() = GateTarget.FileControl
    override val logged get() = true
    override val wideTarget get() = true

    /** The files leave the phone, and no button on the page has to say so. */
    override fun askFirst(args: JsonObject): ConfirmationRequest? =
        ConfirmationRequest(IrrevAction.submit, "", (listOf("Upload file") + names(args)).joinToString("\n"), null, "ezer:web")

    override suspend fun work(a: Args, port: WebPort, ctx: ToolContext): ToolExecution {
        val ref = a.ref()!!
        val paths = a.strList("paths", 1, UPLOAD_MAX_FILES, itemMax = PATH_MAX)!!
        for (path in paths) when (check(path, ctx.web!!.workspacePath)) {
            WorkspacePathCheck.Ok -> Unit
            WorkspacePathCheck.Outside -> return fail("path_outside_workspace", Feedback.format("upload.outside", "path" to path, "workspace" to WORKSPACE_PREFIX))
            WorkspacePathCheck.NotFound -> return fail("file_not_found", Feedback.format("upload.not_found", "path" to path))
        }
        return ctx.withPortRef(ref) { at -> ctx.action(port.upload(at!!.first, at.second, paths)) }
    }

    /** Only plain paths, so that what is checked is what is read. Without a workspace nothing is inside it. */
    private fun check(path: String, inside: ((String) -> WorkspacePathCheck)?): WorkspacePathCheck {
        val parts = path.removePrefix(WORKSPACE_PREFIX).split('/')
        val plain = path.startsWith(WORKSPACE_PREFIX) && parts.none { it.isEmpty() || it == "." || it == ".." }
        return if (plain && inside != null) inside(path) else WorkspacePathCheck.Outside
    }

    private fun names(o: JsonObject) = o.list("paths").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = names(o).joinToString(", ")

    private const val PATH_MAX = 1_000
}

internal object InteractTool : WebTool(
    "web_interact", Verb.Interact, Risk.External, null,
    linkedMapOf(
        "action" to str("What to do.", listOf("hover", "drag", "select", "key", "dialog")),
        "ref" to str("Element from the latest web_observe/web_list_elements: hover target, drag start, or the drop-down for select."),
        "snapshotId" to str("snapshotId of that web_observe/web_list_elements result (also used for toRef)."),
        "x" to int("Instead of ref for hover/drag: point 0-999 across the screen.", 0, 999), "y" to int("Instead of ref for hover/drag: point 0-999 down the screen.", 0, 999),
        "toRef" to str("drag: element to release over."),
        "toX" to int("drag: release point 0-999 across, instead of toRef.", 0, 999), "toY" to int("drag: release point 0-999 down, instead of toRef.", 0, 999),
        "steps" to int("drag: mouse moves between press and release, 1-$DRAG_STEPS_MAX (default $DRAG_STEPS_DEFAULT).", 1, DRAG_STEPS_MAX),
        "option" to str("select: the option's shown text or its value."),
        "answer" to str("dialog: accept (OK) or dismiss (Cancel) the page's open dialog.", listOf("accept", "dismiss")),
        "text" to str("dialog: text to enter into a prompt dialog before accepting (default: its prefilled text)."),
        "key" to str("key: one key (Enter, Tab, Escape, Backspace, Delete, Space, ArrowUp/Down/Left/Right, Home, End, PageUp, PageDown, a letter or digit), optionally after Control+, Shift+, Alt+ or Meta+."),
    ), listOf("action"),
) {
    override val gateTarget get() = GateTarget.Interact
    override val logged get() = true
    override val showsScreenAfter get() = true
    override val reportsEffect get() = true

    /** What each action understands. Anything else would be left out without a word. */
    private val TAKES = mapOf(
        "hover" to setOf("ref", "snapshotId", "x", "y"), "drag" to setOf("ref", "snapshotId", "x", "y", "toRef", "toX", "toY", "steps"),
        "select" to setOf("ref", "snapshotId", "option"), "key" to setOf("key"), "dialog" to setOf("answer", "text"),
    )

    override suspend fun work(a: Args, port: WebPort, ctx: ToolContext): ToolExecution {
        val action = a.choice("action", TAKES.keys.toList(), "must be hover, drag, select, key or dialog")
        a.o.keys.firstOrNull { k -> k != "action" && k != "reason" && k !in TAKES.getValue(action) }
            ?.let { k -> throw ArgError(k, "not used by action $action; it takes ${TAKES.getValue(action).joinToString()}") }
        return when (action) {
            "hover" -> at(ctx, listOf(start(a) ?: throw ArgError("ref", "give ref+snapshotId or x+y"))) { ctx.action(port.hover(it[0]), reportsEffect = true) }
            "drag" -> {
                val from = start(a) ?: throw ArgError("ref", "give ref+snapshotId or x+y for where the drag starts")
                val steps = a.int("steps", 1, DRAG_STEPS_MAX) ?: DRAG_STEPS_DEFAULT
                at(ctx, listOf(from, end(a))) { ctx.action(port.drag(it[0], it[1], steps), reportsEffect = true) }
            }
            "select" -> {
                val ref = a.ref() ?: throw ArgError("ref", "required for action select")
                val option = a.str("option", max = 200) ?: throw ArgError("option", "required for action select")
                ctx.withPortRef(ref) { at -> ctx.action(port.selectOption(at!!.first, at.second, option), reportsEffect = true) }
            }
            "key" -> ctx.action(port.pressCombo(combo(a.str("key", max = 60) ?: throw ArgError("key", "required for action key"))), reportsEffect = true)
            else -> {
                val answer = a.str("answer") ?: throw ArgError("answer", "required for action dialog: accept or dismiss")
                if (answer != "accept" && answer != "dismiss") throw ArgError("answer", "must be accept or dismiss")
                // An empty text is an answer too.
                val text = (a.o["text"] as? JsonPrimitive)?.takeIf { it.isString && it.content.isEmpty() }?.content ?: a.str("text", max = 2000)
                ctx.action(port.answerDialog(answer == "accept", text), reportsEffect = true)
            }
        }
    }

    private fun combo(text: String): KeyCombo {
        val combo = CdpKeys.parseCombo(text) ?: throw ArgError("key", "not a supported key or combination: '$text'. Use names like Enter, Escape, Tab, ArrowDown, Control+A, Shift+Tab")
        val command = combo.modifiers.any { it == KeyModifier.Control || it == KeyModifier.Meta }
        if (command && combo.key.code in CLIPBOARD) throw ArgError("key", "clipboard shortcuts (copy, cut, paste) are not allowed; use web_type_text to enter text")
        return combo
    }

    private fun start(a: Args): WebPoint? {
        if (a.str("ref") == null) return point(a, "x", "y")
        oneOf(a, "ref", "x", "y")
        return a.ref()!!.let { WebPoint.Ref(it.first, it.second) }
    }

    private fun oneOf(a: Args, ref: String, vararg point: String) {
        point.firstOrNull { a.number(it) != null }?.let { throw ArgError(it, "give either $ref or ${if (ref == "ref") "x+y" else "toX+toY"}, not both") }
    }

    private fun end(a: Args): WebPoint {
        a.str("toRef")?.let { ref ->
            if (!PAGE_REF_RE.matches(ref)) throw ArgError("toRef", "must look like @e3")
            oneOf(a, "toRef", "toX", "toY")
            return WebPoint.Ref(ref, a.str("snapshotId") ?: throw ArgError("snapshotId", "required when toRef is given"))
        }
        return point(a, "toX", "toY") ?: throw ArgError("toRef", "give toRef (with snapshotId) or toX+toY for where the drag ends")
    }

    private fun point(a: Args, across: String, down: String): WebPoint? {
        val x = a.coord(across)
        val y = a.coord(down)
        if (x == null && y == null) return null
        return WebPoint.Xy(x ?: throw ArgError(across, "give both $across and $down"), y ?: throw ArgError(down, "give both $across and $down"))
    }

    /** Turns the refs the model knows into those of the browser, all of the same moment. */
    private suspend fun at(ctx: ToolContext, asked: List<WebPoint>, act: suspend (List<WebPoint>) -> ToolExecution): ToolExecution {
        val screen = if (asked.any { it is WebPoint.Xy }) ctx.lastOrSnapshot() else null
        val points = asked.map { if (it is WebPoint.Xy && screen != null) WebPoint.Xy(toPx(it.x, screen.width), toPx(it.y, screen.height)) else it }
        val refs = ctx.session.stabilizer ?: return act(points)
        var moved = false
        val found = points.map { p ->
            if (p !is WebPoint.Ref) return@map p to null
            when (val r = refs.resolve(p.ref, p.snapshotId)) {
                is Resolved.Stale -> return refExpired(Feedback["ref_expired"], r.cause.wire)
                is Resolved.Current -> { moved = moved || r.relocated; WebPoint.Ref(r.portRef, r.portSnapshotId) to r }
            }
        }
        val done = act(found.map { it.first })
        val first = found.firstNotNullOfOrNull { it.second } ?: return done
        return done.with(
            content = if (moved && done.worked) JsonObject(done.content + ("relocated" to JsonPrimitive(true))) else done.content,
            record = JsonObject(done.record + buildJsonObject { put("portRef", first.portRef); put("portSnapshotId", first.portSnapshotId) }),
        )
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) =
        listOfNotNull(o.argStr("action"), o.argStr("option")?.let { "\"$it\"" }, o.argStr("key"), o.argStr("answer"), refTarget(o, r, ctx.session.lastSnapshot), o.argStr("toRef")?.let { "→ $it" }).joinToString(" ")

    private val CLIPBOARD = setOf("KeyC", "KeyX", "KeyV")
}
