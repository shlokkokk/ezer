package com.shlok.ezer.core.cap.phone

import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.Paced
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.engine.screen.IdleScroll
import com.shlok.ezer.core.engine.screen.PlacePace
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.screen.observation.Look
import com.shlok.ezer.core.screen.uistate.DwellStop
import com.shlok.ezer.core.screen.uistate.EffectKind
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.Surface
import com.shlok.ezer.core.screen.uistate.dwellStopped
import com.shlok.ezer.core.screen.uistate.sessions
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.tool.PACKAGE_NAME_RE
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal class PhoneCapability(
    val screen: ScreenPort,
    
    val deepLinks: Boolean,
    pacing: AppPacing = AppPacing.Off,
    appTempo: (String) -> AppTempo = { AppTempo.NORMAL },
    appCapped: (String) -> Boolean = { false },
    idle: IdleScroll? = null,
) : Capability {
    val dwell = AppDwell(pacing, appTempo, appCapped, idle)

    override val id = PHONE
    private val tools = PhoneGroup.tools

    override val folds = true

    override fun status(): CapabilityStatus = CapabilityStatus.Available

    override fun tools(): List<AgentTool> = tools

    override val family = PHONE_FAMILY

    override val surface = Surface(PHONE_FAMILY, screen, declaredTarget = { app ->
        if (!PACKAGE_NAME_RE.matches(app)) throw ArgError("app", "must be an Android package name")
        app
    }, targetNote = "the exact package name of the app")

    
    override fun sections(env: PromptEnv): List<String> {
        if (!env.isOpen(id) || tools.none { it.verb in SECTION_VERBS && it.name in env.offered }) return emptyList()
        val access = screen.appAccess.current()
        return listOfNotNull(
            env.gate(Prompts.capability(PHONE)),
            Prompts.capability(APP_ACCESS).takeIf { access.blocked.isNotEmpty() },
        )
    }

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = this
        dwell.onIdleScroll = { ctx.sessions[id]?.movedByEzer() }
    }

    
    override fun onTaskEnd(ctx: ToolContext) {
        // It outlives the step that started it, and must not tap anything once the task is over.
        splashWatch?.cancel()
        splashWatch = null
    }

    
    override fun onUserAnswered(ctx: ToolContext) = dwell.userAnswered()

    
    override fun onOutwardEnd(ctx: ToolContext, site: String, done: Boolean) = dwell.outwardEnd(site, done)

    
    override suspend fun beforeWrite(ctx: ToolContext, verb: Verb?, outward: Boolean): Paced {
        if (!dwell.paced) return Paced.NONE
        val shown = ctx.sessions[id]?.lastSnapshot
        return try {
            val d = dwell.before(shown?.packageName, shown?.let(::textChars) ?: 0, gate = !outward && verb in BROWSES,
                port = screen.takeIf { verb in IDLE_BEFORE })
            Paced(d.waitMs, d.idleScrolls)
        } catch (e: DwellStop) {
            Paced(stop = dwellStopped(e))
        }
    }

    
    override fun afterWrite(ctx: ToolContext, verb: Verb?, result: JsonObject) {
        if (!dwell.paced) return
        val effect = result["effect"] as? JsonObject
        val kind = EffectKind.of((effect?.get("kind") as? JsonPrimitive)?.contentOrNull)
        val newScreen = kind == EffectKind.Done || kind == EffectKind.PlaceChanged
        val app = (effect?.get("to") as? JsonPrimitive)?.contentOrNull ?: ctx.sessions[id]?.lastSnapshot?.packageName
        dwell.after(app, newScreen, counts = verb != Verb.Scroll)
    }

    
    override suspend fun freshLook(ctx: ToolContext, withImage: Boolean): Look? = ctx.sessions[id]?.freshLook(withImage)

    
    var splashWatch: kotlinx.coroutines.Job? = null

    
    var commandFailures = 0

    
    var commandSteered = false

    companion object {
        val KEY = CapabilityKey<PhoneCapability>(PHONE)
        private val SECTION_VERBS = setOf(Verb.LaunchApp, Verb.ListApps)

        
        private const val APP_ACCESS = "app-access"

        
        private val BROWSES = setOf(Verb.Tap, Verb.Swipe, Verb.Back, Verb.PressKey, Verb.PhoneGesture)

        
        private val IDLE_BEFORE = setOf(Verb.Back, Verb.PressKey, Verb.Scroll)

        
        internal fun textChars(s: ScreenSnapshot): Int =
            s.elements.filter { !it.editable && !it.hint }.sumOf { it.name.codePointCount(0, it.name.length) }

        
        fun tools(): List<AgentTool> = PhoneGroup.tools
    }
}

internal val ToolContext.phone: PhoneCapability get() = this[PhoneCapability.KEY]!!
