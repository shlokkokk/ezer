package com.shlok.ezer.core.cap.audio

import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.media.AudioPort
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.ToolContext

const val AUDIO = "audio"

internal class AudioCapability(
    val port: AudioPort?,
    val saveEnabled: Boolean,
    private val askBeforeSave: Boolean,
    val speakTool: Boolean,
) : Capability {
    override val id = AUDIO
    override val folds = true

    override fun status(): CapabilityStatus =
        if (port != null) CapabilityStatus.Available else CapabilityStatus.Unavailable("no voice model")

    override fun tools(): List<AgentTool> = AudioGroup.forTask(saveEnabled, askBeforeSave, speakTool)

    override fun sections(env: PromptEnv): List<String> =
        if (env.isOpen(id) && tools().any { it.name in env.offered }) listOf(env.gate(Prompts.capability(AUDIO))) else emptyList()

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = this
    }

    companion object {
        val KEY = CapabilityKey<AudioCapability>(AUDIO)
    }
}
