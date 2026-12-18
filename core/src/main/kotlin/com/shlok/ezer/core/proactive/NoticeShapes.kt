package com.shlok.ezer.core.proactive

object NoticeShapes {
    fun apply(r: NoticeRecord): NoticeRecord = when {
        r.conversation || r.messages.isNotEmpty() -> styled(r)
        else -> r
    }

    
    private fun styled(r: NoticeRecord): NoticeRecord {
        val name = r.conversationTitle?.trim().orEmpty()
        if (name.isEmpty()) return if (r.group == true) r.copy(titleIsSpeaker = true) else r
        val rest = r.title.trim().removePrefix(name).trimStart()
        val speaker = if (rest.startsWith(":") || rest.startsWith("\uFF1A")) rest.drop(1).trim() else ""
        return r.copy(title = name, sender = speaker.takeIf { it.isNotEmpty() && it != name }, group = if (r.group == false) null else true)
    }


}
