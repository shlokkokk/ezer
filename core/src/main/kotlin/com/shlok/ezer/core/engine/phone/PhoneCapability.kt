package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.Paced
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.engine.screen.IdleScroll
import com.shlok.ezer.core.engine.screen.session.sessions
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.screen.observation.Look
import com.shlok.ezer.core.screen.uistate.DwellStop
import com.shlok.ezer.core.screen.uistate.ScreenFamily
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.Surface
import com.shlok.ezer.core.screen.uistate.dwellStopped
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.tool.PACKAGE_NAME_RE
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.Verb
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.JsonObject

/** The phone screen of one task. [screenTools]: what every screen can do, made for the phone. */
internal class PhoneCapability(
    val screen: ScreenPort, val deepLinks: Boolean, pacing: AppPacing = AppPacing.Off, appTempo: (String) -> AppTempo = { AppTempo.NORMAL }, appCapped: (String) -> Boolean = { false },
    idle: IdleScroll? = null, private val screenTools: List<AgentTool> = emptyList(),
) : Capability {
    override val id get() = PHONE
    val dwell = AppDwell(pacing, appTempo, appCapped, idle)
    override val folds get() = true
    override val family: ScreenFamily get() = PHONE_FAMILY
    override val surface = Surface(PHONE_FAMILY, screen, ::app, "the exact package name of the app")
    private var splashWatch: Job? = null

    /** Shell commands that failed one after the other, and whether the task was already told to use a tool instead. */
    var commandFailures = 0
    var commandSteered = false

    override fun status() = CapabilityStatus.Available
    override fun tools(): List<AgentTool> = screenTools + PhoneGroup.tools
    override fun sections(env: PromptEnv): List<String> =
        if (!env.isOpen(id) || (LaunchApp.name !in env.offered && ListApps.name !in env.offered)) emptyList()
        else listOfNotNull(env.gate(Prompts.capability(PHONE)), if (screen.appAccess.current().blocked.isNotEmpty()) Prompts.capability("app-access") else null)

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = this
        dwell.onIdleScroll = { ctx.sessions[id]?.movedByEzer() }
    }

    override fun onTaskEnd(ctx: ToolContext) = stopSplashWatch()

    /** Not a part of the call that opened the app, or the call would only end with it. It ends with the task. */
    suspend fun watchSplash(pkg: String) {
        stopSplashWatch()
        splashWatch = SplashAdSkipper.watch(CoroutineScope(coroutineContext.minusKey(Job) + SupervisorJob()), screen, pkg)
    }

    fun stopSplashWatch() { splashWatch?.cancel(); splashWatch = null }

    override fun onUserAnswered(ctx: ToolContext) = dwell.userAnswered()
    override fun onOutwardEnd(ctx: ToolContext, site: String, done: Boolean) = dwell.outwardEnd(ctx.sessions[id]?.lastSnapshot?.packageName, done)

    override suspend fun beforeWrite(ctx: ToolContext, verb: Verb?, outward: Boolean): Paced {
        if (!dwell.paced) return Paced.NONE
        val shown = ctx.sessions[id]?.lastSnapshot
        return try {
            val stay = dwell.before(shown?.packageName, shown?.elements.orEmpty().sumOf { it.name.length }, gate = verb in OPENS, port = screen.takeUnless { outward || verb in AIMS })
            Paced(stay.waitMs, stay.idleScrolls)
        } catch (e: DwellStop) {
            Paced(stop = dwellStopped(e))
        }
    }

    override fun afterWrite(ctx: ToolContext, verb: Verb?, result: JsonObject) {
        val effect = result["effect"] as? JsonObject
        val moved = effect?.text("kind").let { it == "done" || it == "place_changed" }
        dwell.after(effect?.text("to") ?: ctx.sessions[id]?.lastSnapshot?.packageName, newScreen = moved || verb in STARTS && result.flag("ok"), counts = verb in OPENS)
    }

    override suspend fun freshLook(ctx: ToolContext, withImage: Boolean): Look? = ctx.sessions[id]?.freshLook(withImage)

    /** The app the model names in a question to the user. */
    private fun app(name: String): String = name.takeIf(PACKAGE_NAME_RE::matches) ?: throw ArgError("app", "must be an Android package name")

    companion object {
        val KEY = CapabilityKey<PhoneCapability>("engine_phone")

        /** These start an app or a page of one, whatever the screen showed before. */
        private val STARTS = setOf(Verb.LaunchApp, Verb.OpenLink, Verb.ShareText, Verb.ShareAudio, Verb.ShareImage, Verb.ShareVideo)
        private val OPENS = STARTS + setOf(Verb.Tap, Verb.Back, Verb.PressKey)

        /** These go to a place that was read before, so nothing may move the screen. */
        private val AIMS = setOf(Verb.Tap, Verb.TypeText, Verb.ClearText, Verb.Swipe, Verb.PhoneGesture, Verb.SetWheel, Verb.Scroll)
    }
}
