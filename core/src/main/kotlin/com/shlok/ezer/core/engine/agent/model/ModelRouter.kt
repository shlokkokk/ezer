package com.shlok.ezer.core.engine.agent.model

import com.shlok.ezer.core.engine.agent.batch.DO_STEPS_TOOL
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.tool.Verb

/** What is known about the last step when the model for the next one is chosen. */
data class StepContext(
    val step: Int, val lastOk: Boolean, val lastHadGuard: Boolean, val lastChanged: Boolean?, val lastWasRecovery: Boolean, val sameAppAsLast: Boolean,
    val hasImages: Boolean = false, val userSpoke: Boolean = false,
)

/** Gives easy steps to a small, fast model and everything else to the main one. */
class ModelRouter(private val main: ChatModel, light: ChatModel?, fallbacks: List<ChatModel> = emptyList()) {
    private class Small(val model: ChatModel) { val pool = model.asPool() }

    private val mainPool = main.asPool()
    private val small = (listOfNotNull(light) + fallbacks).map(::Small)

    /** [small] after the last one: only the main model is left. */
    private var at = 0
    private var forMain = 0

    val currentLight: ChatModel? get() = small.getOrNull(at.coerceAtMost(small.lastIndex))?.model

    /** A model that cannot call tools is of no use for a step. */
    val active: Boolean get() = small.getOrNull(at)?.pool?.members.orEmpty().any { it.model.capabilities.toolCalls }

    /** Leaves the current small model for the rest of the task. False when there is no other. */
    fun switchToNextLight(): Boolean {
        if (at < small.size) at++
        return at < small.size
    }

    fun disable() { switchToNextLight() }

    fun pick(ctx: StepContext): ChatModel {
        val trouble = !ctx.lastOk || ctx.lastHadGuard || ctx.lastChanged == false
        if (trouble) noteTrouble()
        if (forMain > 0) { forMain--; return main }
        val light = currentLight.takeIf { active } ?: return main
        val easy = ctx.step > 1 && ctx.sameAppAsLast && !ctx.lastWasRecovery && !ctx.userSpoke
        return if (easy && (light.capabilities.vision || !ctx.hasImages)) light else main
    }

    fun noteTrouble() { forMain = TROUBLE_STEPS }

    fun isLight(m: ChatModel): Boolean = small.any { it.has(m) }
    fun groupOf(m: ChatModel): String? = small.find { it.has(m) }?.pool?.groupName ?: mainPool.takeIf { !isLight(m) && (m === main || it.owns(m)) }?.groupName

    private fun Small.has(m: ChatModel) = model === m || pool.owns(m)

    companion object {
        const val TROUBLE_STEPS = 2

        /** Steps that end or stop a task, that the user is asked in, or in which a small mistake is dear. */
        private val FOR_MAIN = setOf(
            Verb.EndNotDone, Verb.AskUser, Verb.AskForList, Verb.HandToUser, Verb.RequestConfirmation, Verb.HandleObstacle,
            Verb.PhoneRun, Verb.PhoneFind, Verb.PhoneDialog, Verb.PhoneGesture, Verb.PhoneCommand, Verb.RootCommand, Verb.Collect,
            Verb.RunCommand, Verb.RunBundledScript, Verb.JobStatus, Verb.JobOutput, Verb.JobStop,
            Verb.ReadFile, Verb.WriteFile, Verb.EditFile, Verb.ListFiles, Verb.SearchFiles, Verb.ShareFile, Verb.ViewImage,
        )
        internal val RECOVERY_VERBS = setOf(Verb.AskUser, Verb.AskForList, Verb.HandToUser, Verb.RequestConfirmation)
        internal val APP_SWITCH_VERBS = setOf(Verb.LaunchApp, Verb.OpenLink, Verb.Navigate, Verb.Tabs, Verb.ShareText, Verb.ShowAlarms, Verb.AddCalendarEvent)

        fun mainOnly(name: String, verb: Verb?): Boolean = name == DO_STEPS_TOOL || verb in FOR_MAIN
    }
}

/** Remembers how the last step went. */
internal class StepTrack {
    private data class Last(val ok: Boolean = true, val guard: Boolean = false, val changed: Boolean? = null, val recovery: Boolean = false, val switches: Boolean = false)

    private var last = Last()
    private var app: String? = null
    private var stayed = false

    fun context(step: Int, hasImages: Boolean) =
        StepContext(step, last.ok, last.guard, last.changed, last.recovery, stayed && !last.switches, hasImages)

    fun markRecovery() { last = last.copy(recovery = true) }

    /** [app]: null when the step does not say where it was. */
    fun after(verb: Verb?, ok: Boolean, guard: Boolean, changed: Boolean?, recovery: Boolean, app: String?) {
        last = Last(ok, guard, changed, recovery || verb in ModelRouter.RECOVERY_VERBS, verb in ModelRouter.APP_SWITCH_VERBS)
        val now = app ?: this.app
        stayed = now != null && now == this.app
        this.app = now
    }
}
