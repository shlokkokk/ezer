package com.shlok.ezer.core.cap.image

import com.shlok.ezer.core.tool.AgentTool

internal object ImageGroup {
    
    val tools: List<AgentTool> = listOf(ImageGenerate, ImageEdit, ImageSave(ask = true))

    
    fun forTask(saveEnabled: Boolean, askBeforeSave: Boolean): List<AgentTool> = buildList {
        add(ImageGenerate)
        add(ImageEdit)
        if (saveEnabled) add(ImageSave(askBeforeSave))
    }
}
