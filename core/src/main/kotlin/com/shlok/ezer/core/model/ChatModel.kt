package com.shlok.ezer.core.model

interface ChatModel {
    val capabilities: Capabilities

    
    val name: String get() = ""

    
    suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply
}

interface StreamingChatModel : ChatModel {
    
    suspend fun completeStreaming(
        system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
    ): ModelReply
}
