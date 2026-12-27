package com.shlok.ezer.core.engine.proactive

data class NoticeMessage(
    val sender: String?,
    val text: String,
    val atMs: Long,
)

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
    val said: String
        get() = if (messages.isNotEmpty()) {
            messages.joinToString("\n") { m ->
                if (!m.sender.isNullOrBlank()) "${m.sender}: ${m.text}" else m.text
            }
        } else if (!sender.isNullOrBlank()) {
            "$sender: $text"
        } else {
            text
        }
}
