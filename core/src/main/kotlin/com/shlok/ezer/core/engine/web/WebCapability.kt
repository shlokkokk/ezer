package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.Paced
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.engine.agent.talk.AttachedPage
import com.shlok.ezer.core.engine.screen.IdleScroll
import com.shlok.ezer.core.engine.screen.PlacePace
import com.shlok.ezer.core.engine.screen.session.sessions
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.screen.observation.Look
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.screen.observation.Trust
import com.shlok.ezer.core.screen.uistate.ScreenFamily
import com.shlok.ezer.core.screen.uistate.Surface
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.workspace.WorkspacePathCheck
import java.net.IDN
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

/** The browser of one task. [workspacePath]: whether a file may be uploaded. [screenTools]: what every screen can do, made for the web. */
internal class WebCapability(
    val port: WebPort?, val workspacePath: ((String) -> WorkspacePathCheck)?, pacing: PagePacing, pace: (String) -> PlacePace = { PlacePace.NORMAL }, idle: IdleScroll? = null,
    private val screenTools: List<AgentTool> = emptyList(),
) : Capability {
    override val id get() = WEB
    val dwell = PageDwell(pacing, pace, idle)
    override val folds get() = true
    override val family: ScreenFamily get() = WEB_FAMILY
    override val surface: Surface? = port?.let {
        Surface(WEB_FAMILY, PacedPage(it, dwell), ::site, "the site host shown as currentSite (e.g. shop.example.com)", mode = { orNull { it.siteMode() } })
    }

    override fun status() = if (port != null) CapabilityStatus.Available else CapabilityStatus.Unavailable("no browser")
    override fun preload(task: String) = port != null && AttachedPage.has(task)
    override fun userWords(text: String): String = AttachedPage.words(text)
    override fun tools(): List<AgentTool> = screenTools + WEB_ONLY_TOOLS
    override fun sections(env: PromptEnv): List<String> =
        if (WEB_ONLY_TOOLS.any { it.name in env.offered } && env.isOpen(id)) listOf(env.gate(Prompts.capability(WEB))) else emptyList()

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = this
        dwell.onWait = { ctx.pacedWaitMs += it }
        dwell.onIdleScroll = { ctx.idleScrolls += it }
        dwell.afterIdle = { ctx.sessions[id]?.reprobe() }
    }

    override fun onUserAnswered(ctx: ToolContext) = dwell.userAnswered()
    override fun onOutwardStart(ctx: ToolContext, site: String) = dwell.outwardStart(site)
    override fun onOutwardEnd(ctx: ToolContext, site: String, done: Boolean) = dwell.outwardEnd(site, done)

    override suspend fun freshLook(ctx: ToolContext, withImage: Boolean): Look? = ctx.sessions[id]?.freshLook(withImage) {
        orNull { port?.readPage(LOOK_CHARS, 0, scrollLazy = false) }?.text?.takeIf { it.isNotBlank() }
            ?.let { Observation(ObsKind.Read, "Page text (beginning):\n$it", source = id, trust = Trust.Untrusted) }
    }

    private suspend fun <T> orNull(ask: suspend () -> T): T? = try { ask() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    /** The site the model names in a question to the user. It must be one that exists as a name, so that the user can check it. */
    private fun site(app: String): String {
        val host = app.trim().takeIf { it.none { c -> c in "/:?#@\\" || c.isWhitespace() } }?.let { runCatching { IDN.toASCII(it).lowercase().removePrefix("www.") }.getOrNull() }
        return host?.takeIf(HOST::matches) ?: throw ArgError("app", "on the web surface, must be the site host shown as currentSite, e.g. shop.example.com")
    }

    companion object {
        val KEY = CapabilityKey<WebCapability>("engine_web")
        private const val LOOK_CHARS = 3_000
        private val HOST = Regex("[a-z0-9-]+(\\.[a-z0-9-]+)+")
    }
}
