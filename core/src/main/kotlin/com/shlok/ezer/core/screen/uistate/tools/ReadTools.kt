package com.shlok.ezer.core.screen.uistate.tools

import com.shlok.ezer.core.engine.screen.ScreenDiagnosis
import com.shlok.ezer.core.engine.screen.visual.Recall
import com.shlok.ezer.core.prompt.Feedback
import com.shlok.ezer.core.safety.gate.IrreversibleDetector
import com.shlok.ezer.core.screen.uistate.ScreenFamily
import com.shlok.ezer.core.screen.uistate.lastSnapshot
import com.shlok.ezer.core.screen.uistate.screen
import com.shlok.ezer.core.screen.uistate.screenText
import com.shlok.ezer.core.screen.uistate.session
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.HINT_DISPLAY_CAPTURE
import com.shlok.ezer.core.tool.HINT_PROTECTED
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.okObj
import com.shlok.ezer.core.tool.str
import com.shlok.ezer.core.workspace.SandboxError
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class Observe(f: ScreenFamily) : ScreenTool(f, "observe") {
    override val verb = Verb.Observe
    override val label = "Look at screen"
    override val risk = Risk.Read
    override val def by lazy { ToolDef(name, describe()) }

    override suspend fun execute(a: Args, ctx: ToolContext) = ctx.session.observe(
        withImage = ctx.config.visionEnabled && !ctx.config.adaptiveVision,
        adaptiveImage = ctx.config.visionEnabled && ctx.config.adaptiveVision,
    )
}

internal class ListElements(f: ScreenFamily) : ScreenTool(f, "list_elements") {
    override val verb = Verb.ListElements
    override val label = "Read screen elements"
    override val risk = Risk.Read
    override val def by lazy { ToolDef(name, describe()) }

    override suspend fun execute(a: Args, ctx: ToolContext) = ctx.session.observe(withImage = false, recordFrame = false)
}

/** Seeing models receive the image; any task with a workspace can save it for delivery to the user. */
internal class Screenshot(f: ScreenFamily) : ScreenTool(f, "screenshot") {
    override val verb = Verb.Screenshot
    override val label = "Screenshot"
    override val risk = Risk.Read
    override val def by lazy { ToolDef(name, describe(), mapOf(
        "savePath" to str("Optional new PNG path under /workspace. Save the screenshot there, then use share_file to give it to the user."))) }

    override fun usable(ctx: ToolContext) = ctx.config.visionEnabled || ctx.config.saveScreenshot != null
    override fun readOnly(args: JsonObject) = "savePath" !in args

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val savePath = a.str("savePath", max = 4096)
        if (savePath == null && !ctx.config.visionEnabled)
            return fail("save_path_required", "This model cannot view images. Set savePath to a new .png path under /workspace to capture a screenshot for the user.")
        if (savePath != null && ctx.config.saveScreenshot == null)
            return fail("screenshot_save_unavailable", "Saving screenshots is not available for this task.")
        val screen = ctx.screen
        if (screen.isProtected()) return ToolExecution(buildJsonObject {
            put("ok", false); put("error", "protected_content"); put("protected", true)
            put("message", HINT_PROTECTED); put("recoverable", true)
        })
        val png = screen.screenshotPng()
        if (png == null) {
            val captureError = screen.peek().captureError
            if (captureError == ScreenDiagnosis.DISPLAY_CAPTURE_UNAVAILABLE) {
                return fail(captureError, HINT_DISPLAY_CAPTURE, recoverable = false)
            }
            return fail("screenshot_unavailable", Feedback["screenshot_unavailable"])
        }
        // Recheck before writing a persistent image if the screen changed during capture.
        if (savePath != null && screen.isProtected()) return fail("protected_content", HINT_PROTECTED)
        val saved = if (savePath == null) null else try { ctx.config.saveScreenshot!!.invoke(savePath, png) }
            catch (e: SandboxError) { return fail(e.code, e.message ?: e.code, e.recoverable) }
        val s = ctx.lastSnapshot
        val shots = ctx.shots
        val shotId = shots.next()
        shots.remember(Recall(shotId, ctx.currentStep, s?.packageName, png, s?.let(::screenText).orEmpty()))
        return ToolExecution(okObj {
            s?.let { put("width", it.width); put("height", it.height) }; put("screenshotId", shotId)
            saved?.let { put("path", it); put("size", png.size); put("hint", "Use share_file with this path to deliver the screenshot to the user.") }
        }, image = png.takeIf { ctx.config.visionEnabled }, imageIds = if (ctx.config.visionEnabled) listOf(shotId) else emptyList(),
            followUpTools = if (saved == null) emptyList() else listOf(Verb.ShareFile))
    }
}

