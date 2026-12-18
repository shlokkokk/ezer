package com.shlok.ezer.core.cap.video

import com.shlok.ezer.core.tool.AgentTool

internal object VideoGroup {
    val tools: List<AgentTool> = listOf(VideoFrames, VideoInfoTool, VideoSave, VideoGenerate)
}
