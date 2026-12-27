package com.shlok.ezer.core.engine.screen.tools

import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.engine.screen.ScreenDiagnosis
import com.shlok.ezer.core.engine.screen.ScreenState
import com.shlok.ezer.core.engine.screen.session.Located
import com.shlok.ezer.core.engine.screen.session.locator
import com.shlok.ezer.core.engine.screen.session.screen
import com.shlok.ezer.core.engine.screen.session.session
import com.shlok.ezer.core.engine.screen.sight.LocateResult
import com.shlok.ezer.core.engine.screen.sight.ScreenUnavailable
import com.shlok.ezer.core.prompt.Feedback
import com.shlok.ezer.core.screen.uistate.ScreenFamily
import com.shlok.ezer.core.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.failCode
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.tool.str
import com.shlok.ezer.core.workspace.SandboxError
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

internal class Observe(f: ScreenFamily) : ScreenTool(f, "observe", Verb.Observe, Risk.Read, "Look at screen") {
    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val c = ctx.config
        return ctx.session.observe(withImage = c.visionEnabled && !c.adaptiveVision, recordFrame = c.recordFrames, adaptive = c.adaptiveVision)
    }
}

internal class ListElements(f: ScreenFamily) : ScreenTool(f, "list_elements", Verb.ListElements, Risk.Read, "Read screen elements") {
    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution = ctx.session.observe(withImage = false, recordFrame = false)
}

/** Says why there is no picture. */
private fun hidden(code: String, message: String, recoverable: Boolean) = ToolExecution(buildJsonObject {
    put("ok", false); put("error", code); put("protected", true); put("message", message); put("recoverable", recoverable)
})

private fun secret() = hidden("protected_content", Feedback["protected"], true)

private fun black() = fail(ScreenDiagnosis.DISPLAY_CAPTURE_UNAVAILABLE, Feedback["display_capture_unavailable"], recoverable = false)

internal class Screenshot(f: ScreenFamily) : ScreenTool(
    f, "screenshot", Verb.Screenshot, Risk.Read, "Screenshot",
    mapOf("savePath" to str("Optional new PNG path under /workspace. Save the screenshot there, then use share_file to give it to the user.")),
) {
    override fun usable(ctx: ToolContext) = ctx.config.visionEnabled || ctx.config.saveScreenshot != null

    /** With a path it writes a file. */
    override fun readOnly(args: JsonObject): Boolean = (args["savePath"] as? JsonPrimitive)?.let { it !is JsonNull } != true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val path = a.str("savePath", max = 4096)
        val save = ctx.config.saveScreenshot
        if (path == null && !ctx.config.visionEnabled)
            return fail("save_path_required", "This model cannot view images. Set savePath to a new .png path under /workspace to capture a screenshot for the user.")
        if (path != null && save == null) return fail("screenshot_save_unavailable", "Saving screenshots is not available for this task.")
        val s = ctx.session
        val screen = ctx.screen
        if (screen.isProtected()) return secret()
        val png = screen.screenshotPng()
        // The page may have become a protected one while its picture was taken.
        if (path != null && png != null && screen.isProtected()) return fail("protected_content", Feedback["protected"])
        val now = s.lastSnapshot
        if (png == null) return if (screen.peek().captureError != null) black() else fail("screenshot_unavailable", Feedback["screenshot_unavailable"])
        val saved = if (path == null) null else try { save!!(path, png) } catch (e: SandboxError) { return fail(e.code, e.message.orEmpty(), e.recoverable) }
        val id = s.keep(now, png)
        val content = buildJsonObject {
            put("ok", true)
            now?.let { put("width", it.width); put("height", it.height) }
            put("screenshotId", id)
            if (saved != null) {
                put("path", saved)
                put("size", png.size)
                put("hint", "Use share_file with this path to deliver the screenshot to the user.")
            }
        }
        val seen = ctx.config.visionEnabled
        return ToolExecution(content, images = if (seen) listOf(png) else emptyList(), imageIds = if (seen) listOf(id) else emptyList(), followUpTools = if (saved != null) listOf(Verb.ShareFile) else emptyList())
    }
}

internal class Describe(f: ScreenFamily) : ScreenTool(
    f, "describe", Verb.Describe, Risk.Read, null,
    linkedMapOf("task" to str("What you want to do on this screen right now, 1-1000 characters."), "reason" to str("Why the element list is not enough, 1-300 characters.")), listOf("task", "reason"),
) {
    override val yieldsToSteer: Boolean get() = true
    override fun usable(ctx: ToolContext) = ctx.config.vision != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val task = a.str("task", max = 1000)!!
        a.str("reason", max = 300)
        return try {
            val text = ctx.locator!!.describe(task)
            ctx.session.described = true
            ok { put("description", text) }
        } catch (e: ScreenUnavailable) {
            when (e.reason) {
                "protected_content" -> secret()
                ScreenDiagnosis.DISPLAY_CAPTURE_UNAVAILABLE -> black()
                "no_app_open" -> failCode(e.reason)
                else -> fail(e.reason, e.message.orEmpty())
            }
        } catch (e: CancellationException) { throw e } catch (e: AppAccessDenied) { throw e } catch (e: Exception) {
            fail("vision_unavailable", Feedback.format("vision_unavailable", "error" to (e.message ?: e::class.simpleName)))
        }
    }
}

internal class FindVisually(f: ScreenFamily) : ScreenTool(
    f, "find_visually", Verb.FindVisually, Risk.Read, null,
    linkedMapOf(
        "target" to str("What the element is, e.g. the search icon at the top right. 1-120 characters."), "text" to str("The element's exact on-screen label, if it has one. 1-60 characters."),
    ), listOf("target"),
) {
    override val yieldsToSteer: Boolean get() = true
    override fun usable(ctx: ToolContext) = ctx.config.vision != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val target = a.str("target", max = 120)!!
        val text = a.str("text", max = 60)
        return when (val r = ctx.locator!!.locate(target, text)) {
            is LocateResult.NotFound -> ok { put("found", false); put("reason", r.reason); put("message", r.message) }
            is LocateResult.Found -> {
                ctx.session.locatedInfo[r.ref] = Located(target, text, r.seen, r.unverified)
                ok {
                    put("found", true)
                    put("ref", r.ref); put("snapshotId", r.snapshotId)
                    put("x", r.x); put("y", r.y)
                    r.box?.let { box -> putJsonArray("box") { box.forEach { add(it) } } }
                    r.seen?.let { put("seen", it) }
                    put("source", r.source)
                    if (r.unverified) put("unverified", true)
                    r.note?.let { put("note", it) }
                }
            }
        }
    }
}

/** Says what is wrong with a screen that does not react. */
internal class Diagnose(f: ScreenFamily) : ScreenTool(f, "diagnose", Verb.Diagnose, Risk.Write, "Check screen") {
    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val check = ctx.screen.checkScreen()
        if (check == null) {
            val s = ctx.session.snapshot()
            val usable = s.elements.any { it.meaningful }
            return ok { 
                put(family.placeKey, s.packageName ?: s.unreadableApp); put("usable", usable); put("needsHuman", false)
                if (s.unreadableApp != null) put("hint", Feedback.format("unreadable_window", "app" to s.unreadableApp)) else if (!usable) put("hint", Feedback["screen.no_elements"])
             }
        }
        val state = check.state.wire
        val usable = state == ScreenState.NORMAL.wire && !check.needsHuman
        val hint = when {
            check.cause == ScreenDiagnosis.UNSUPPORTED_BROWSER || check.takeoverReason == ScreenDiagnosis.UNSUPPORTED_BROWSER -> Feedback["unsupported_browser"]
            check.cause == ScreenDiagnosis.DISPLAY_CAPTURE || check.takeoverReason == ScreenDiagnosis.DISPLAY_CAPTURE -> Feedback["display_capture_unavailable"]
            check.cause == ScreenDiagnosis.NO_WINDOW -> Feedback[family.emptyHint]
            check.cause == ScreenDiagnosis.UNREADABLE_WINDOW -> Feedback.format("unreadable_window", "app" to check.currentApp)
            state == ScreenState.PROTECTED.wire -> Feedback["protected"]
            check.takeoverReason == "access_blocked" -> Feedback["barrier.access_blocked"]
            check.needsHuman -> Feedback.format("screen.needs_human", "reason" to check.takeoverReason)
            state == ScreenState.BLANK.wire -> Feedback["screen.blank"]
            state == ScreenState.LOADING.wire -> Feedback["screen.loading"]
            else -> null
        }
        return ok {
            put(family.placeKey, check.currentApp)
            put("state", state)
            put("usable", usable)
            put("needsHuman", check.needsHuman)
            check.takeoverReason?.let { put("takeoverReason", it) }
            check.cause?.let { put("cause", it) }
            hint?.let { put("hint", it) }
        }
    }
}
