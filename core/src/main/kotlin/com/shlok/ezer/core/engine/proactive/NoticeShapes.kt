package com.shlok.ezer.core.engine.proactive

object NoticeShapes {
    fun apply(r: NoticeRecord): NoticeRecord {
        if (!r.conversation && r.messages.isEmpty()) return r
        val convTitle = r.conversationTitle?.takeIf { it.isNotBlank() }
        if (convTitle == null) {
            return if (r.group == true) r.copy(titleIsSpeaker = true) else r
        }
        val extracted = extractSender(r.title, convTitle)
        val group = if (r.group == false) null else true
        return r.copy(
            title = convTitle,
            sender = extracted ?: r.sender,
            group = group,
        )
    }

    private fun extractSender(title: String, convTitle: String): String? {
        if (!title.startsWith(convTitle)) return null
        val rest = title.substring(convTitle.length).trimStart()
        val first = rest.firstOrNull() ?: return null
        if (first != ':' && first != '\uFF1A') return null
        val candidate = rest.substring(1).trim()
        return if (candidate.isNotEmpty() && candidate != convTitle) candidate else null
    }
}
