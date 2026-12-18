package com.shlok.ezer.core.cap.transcribe

import com.shlok.ezer.core.tool.AgentTool

internal object TranscribeGroup {
    val tools: List<AgentTool> = listOf(AudioTranscribe)
}
