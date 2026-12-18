package com.shlok.ezer.core.cap.audio

import com.shlok.ezer.core.tool.AgentTool

internal object AudioGroup {
    val tools: List<AgentTool> = listOf(AudioGenerate, AudioSave(ask = true), Speak)

    fun forTask(saveEnabled: Boolean, askBeforeSave: Boolean, speakTool: Boolean): List<AgentTool> = buildList {
        add(AudioGenerate)
        if (speakTool) add(Speak)
        if (saveEnabled) add(AudioSave(askBeforeSave))
    }
}
