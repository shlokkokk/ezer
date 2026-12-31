package com.shlok.ezer.capsule

import com.shlok.ezer.chat.ConversationSummary
import com.shlok.ezer.chat.PageOrigin
import com.shlok.ezer.core.engine.web.WebUrlPolicy

object PageConversations {
    
    const val SAME_SITE_MS = 2 * 60 * 60 * 1000L

    
    fun pick(all: List<ConversationSummary>, url: String, now: Long): ConversationSummary? {
        val page = pageKey(url)
        val host = WebUrlPolicy.host(url)
        val fromPages = all.filter { it.page != null }.sortedByDescending { it.updatedAt }
        return fromPages.firstOrNull { pageKey(it.page!!.url) == page }
            ?: fromPages.firstOrNull { host != null && it.page!!.host == host && now - it.updatedAt in 0..SAME_SITE_MS }
    }

    
    fun origin(url: String, title: String): PageOrigin? {
        val host = WebUrlPolicy.host(url)?.takeIf { url.startsWith("http", ignoreCase = true) } ?: return null
        return PageOrigin(url, host, title.trim())
    }

    
    fun pageKey(url: String): String = url.substringBefore('#').trimEnd('/')
}
