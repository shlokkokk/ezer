package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.tool.Verb

data class StepContext(
    val step: Int,
    val lastOk: Boolean = true,
    val lastHadGuard: Boolean = false,
    val lastChanged: Boolean? = null,
    val lastWasRecovery: Boolean = false,
    val sameAppAsLast: Boolean = true,
    val hasImages: Boolean = false,
    val userSpoke: Boolean = false,
)

class ModelRouter(
    private val main: ChatModel,
    private val light: ChatModel? = null,
    private val vision: ChatModel? = null,
    private val mainOnlyVerbs: Set<Verb> = MAIN_ONLY_VERBS,
) {
    private var troubleLeft: Int = 0

    fun noteTrouble() {
        troubleLeft = TROUBLE_STEPS
    }

    fun pick(ctx: StepContext): ModelRole {
        if (!ctx.lastOk || ctx.lastHadGuard || ctx.lastChanged == false) {
            noteTrouble()
        }
        if (ctx.userSpoke || ctx.lastWasRecovery || !ctx.sameAppAsLast) {
            return ModelRole.Main
        }
        if (troubleLeft > 0) {
            troubleLeft--
            return ModelRole.Main
        }
        if (ctx.hasImages && vision != null && vision.capabilities.vision) {
            return ModelRole.Vision
        }
        return if (light != null) ModelRole.Light else ModelRole.Main
    }

    fun modelFor(role: ModelRole): ChatModel = when (role) {
        ModelRole.Main -> main
        ModelRole.Vision -> vision ?: main
        ModelRole.Light -> light ?: main
    }

    fun needsMain(call: Part.ToolCall, verbOf: (String) -> Verb? = { null }, isIrreversible: (Part.ToolCall) -> Boolean = { false }): Boolean {
        if (call.name == BatchRunner.DO_STEPS_TOOL) return true
        val verb = verbOf(call.name)
        if (verb != null && verb in mainOnlyVerbs) return true
        return isIrreversible(call)
    }

    companion object {
        const val TROUBLE_STEPS = 2

        val MAIN_ONLY_VERBS: Set<Verb> = setOf(
            Verb.EndNotDone,
            Verb.RequestConfirmation,
            Verb.HandToUser,
            Verb.AskUser,
            Verb.DoEach,
        )
    }
}
