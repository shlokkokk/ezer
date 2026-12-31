package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.engine.safety.verify.EvidenceLedger
import com.shlok.ezer.core.engine.screen.ScreenDiagnosis
import com.shlok.ezer.core.engine.screen.session.action
import com.shlok.ezer.core.engine.screen.session.screen
import com.shlok.ezer.core.engine.screen.session.session
import com.shlok.ezer.core.engine.tool.LinkRules
import com.shlok.ezer.core.engine.workspace.WorkspacePaths as SandboxPaths
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.engine.tool.EvidenceLog
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal object ShareText : PhoneTool(
    "phone_share_text", Verb.ShareText, Risk.Write, "Share text to app",
    linkedMapOf(
        "package" to str("Exact package name of the app to share the text to, e.g. com.example.app."),
        "text" to buildJsonObject { put("type", "string"); put("description", "The text to share, 1-10000 characters."); put("minLength", 1); put("maxLength", 10_000) },
        "reason" to str("Optional: why you share it, e.g. the message the user asked to send to a contact."),
    ),
    required = listOf("package", "text"),
) {
    override val showsScreenAfter get() = true
    override val logged get() = true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val pkg = a.packageName()
        val text = a.str("text", max = 10_000)!!
        val result = ctx.screen.shareText(pkg, text)
        val done = ctx.action(result)
        if (result !is ActionResult.Ok) return done
        ctx.appOpened = true
        return (if (result.chooser == null) done.hinting(Feedback["share.opened"]) else done).unlessUnreadable(pkg, ctx)
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = o.text("package")

    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> =
        if (r.worked) listOf(Observation(ObsKind.Fact, "$name opened the share sheet in ${o.text("package")} (not sent yet)", source = PHONE)) else emptyList()
}

/** Hands a file of the workspace to an app. Only offered where the phone can do it. */
internal sealed class ShareFileTool(name: String, verb: Verb, private val kind: String, what: String, example: String) : PhoneTool(
    name, verb, Risk.Write, "Share $kind to app",
    linkedMapOf(
        "package" to str("Exact package name of the app to share the $kind to, e.g. com.example.app."), "path" to str("Workspace $kind path, e.g. $example."),
        "text" to str("Optional caption to share with the $what, at most 2000 characters."),
    ),
    required = listOf("package", "path"),
) {
    override val showsScreenAfter get() = true
    override val logged get() = true

    protected abstract fun can(screen: ScreenPort): Boolean
    protected abstract suspend fun share(screen: ScreenPort, pkg: String, path: String, text: String?): ActionResult
    final override fun available(ctx: ToolContext): Boolean = can(ctx.screen)

    final override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val pkg = a.packageName()
        val path = a.str("path", max = 500)!!
        if (!path.startsWith(ROOT) || path.removePrefix(ROOT).split('/').any { it.isEmpty() || it == "." || it == ".." }) throw ArgError("path", "must be a workspace $kind path under $ROOT")
        val text = a.str("text", max = 2_000)
        return ctx.action(share(ctx.screen, pkg, path, text)).also { if (it.worked) ctx.appOpened = true }
    }

    final override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = o.text("package")

    final override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> =
        if (r.worked) listOf(Observation(ObsKind.Fact, "$name opened the share sheet for $kind ${o.text("path")} (not sent yet)", source = PHONE)) else emptyList()

    private companion object { const val ROOT = SandboxPaths.WORKSPACE + "/" }
}

internal object ShareAudio : ShareFileTool("phone_share_audio", Verb.ShareAudio, "audio", "audio", "/workspace/out/audio/line.wav") {
    override fun can(screen: ScreenPort) = screen.canShareAudio
    override suspend fun share(screen: ScreenPort, pkg: String, path: String, text: String?) = screen.shareAudio(pkg, path, text)
}

internal object ShareImage : ShareFileTool("phone_share_image", Verb.ShareImage, "image", "image", "/workspace/out/images/cat.png or /workspace/inbox/photo.jpg") {
    override fun can(screen: ScreenPort) = screen.canShareImage
    override suspend fun share(screen: ScreenPort, pkg: String, path: String, text: String?) = screen.shareImage(pkg, path, text)
}

internal object ShareVideo : ShareFileTool("phone_share_video", Verb.ShareVideo, "video", "video", "/workspace/out/video/clip.mp4") {
    override fun can(screen: ScreenPort) = screen.canShareVideo
    override suspend fun share(screen: ScreenPort, pkg: String, path: String, text: String?) = screen.shareVideo(pkg, path, text)
}

internal object OpenLink : PhoneTool(
    "phone_open_link", Verb.OpenLink, Risk.Write, null,
    linkedMapOf(
        "uri" to str("The link to open, e.g. a link from the reference notes, or package:<name> for app details."), "action" to str("An Android settings action (android.settings.*)."),
        "package" to str("Exact package name of the app that should open the link; required for http(s) links."),
    ),
    words = listOf("settings_actions" to LinkRules.SETTINGS_ACTIONS.joinToString(), "app_details" to LinkRules.APP_DETAILS),
) {
    override val batchable get() = true
    override val routable get() = true
    override val showsScreenAfter get() = true
    override val logged get() = true
    override fun available(ctx: ToolContext): Boolean = ctx.phone?.deepLinks == true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val uri = a.str("uri")
        val action = a.str("action")
        val pkg = a.str("package")
        LinkRules.check(action, uri, pkg)?.let { return fail("invalid_link", it) }
        if (action == null && !ctx.linkListed(uri, pkg)) return fail("invalid_link", Feedback["link_not_listed"])
        ctx.refusedPay = null
        val done = ctx.action(ctx.screen.openLink(action, uri, pkg))
        if (!done.worked) return done
        ctx.appOpened = true
        val now = ctx.session.peek()
        val pay = now != null && ScreenDiagnosis.paymentText(now.elements.map { it.name }) != null
        val more = buildJsonObject { put("currentApp", now?.packageName); if (pay) put("paymentPage", true) }
        return done.with(content = JsonObject(done.content + more))
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = o.text("action") ?: o.text("uri")
}
