package com.shlok.ezer.core.engine.proactive

/** Brings chat notifications into one shape: the title is the chat, the sender is who wrote. */
object NoticeShapes {
    fun apply(r: NoticeRecord): NoticeRecord {
        if (!r.conversation && r.messages.isEmpty()) return r
        val chat = r.conversationTitle?.trim().orEmpty()
        if (chat.isEmpty()) return if (r.group == true) r.copy(titleIsSpeaker = true) else r
        // Android writes the title of a group as "chat: speaker". Only an app that says "not a group" has a name without one.
        return r.copy(title = chat, sender = speaker(r.title.trim().removePrefix(chat), chat), group = if (r.group == false) null else true)
    }

    private fun speaker(afterChat: String, chat: String): String? {
        val rest = afterChat.trimStart()
        if (!rest.startsWith(':') && !rest.startsWith('\uFF1A')) return null
        return rest.substring(1).trim().takeIf { it.isNotEmpty() && it != chat }
    }
}
