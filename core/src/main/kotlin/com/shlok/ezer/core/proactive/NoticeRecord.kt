package com.shlok.ezer.core.proactive

data class NoticeRecord(
    val key: String,
    val packageName: String,
    val postedAtMs: Long,
    val title: String,
    val text: String,
    val messages: List<NoticeMessage> = emptyList(),
    
    val conversation: Boolean = false,
    val ongoing: Boolean = false,
    val groupSummary: Boolean = false,
    val foregroundService: Boolean = false,
    val clearable: Boolean = true,
    val category: String? = null,
    
    val sender: String? = null,
    
    val group: Boolean? = null,
    
    val conversationTitle: String? = null,
    
    val titleIsSpeaker: Boolean = false,
    
    val silent: Boolean = false,
) {
    
    val said: String get() = if (sender.isNullOrBlank()) text else "$sender: $text"
}

data class NoticeMessage(val sender: String?, val text: String, val atMs: Long)
