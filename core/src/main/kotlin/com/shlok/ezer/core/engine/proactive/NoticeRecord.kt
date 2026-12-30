package com.shlok.ezer.core.engine.proactive

/** A notification as Android handed it over. [group] is null when the app does not say whether it is a group chat. */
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
    /** The title names whoever is speaking in a group, and the group itself is not known. */
    val titleIsSpeaker: Boolean = false,
    val silent: Boolean = false,
) {
    /** The text with its speaker, when that is known. */
    val said: String get() = if (sender.isNullOrBlank()) text else "$sender: $text"
}

/** One line of a chat notification. [atMs] comes from the app and can be anything, see [NoticeDedup.trusted]. */
data class NoticeMessage(val sender: String?, val text: String, val atMs: Long)
