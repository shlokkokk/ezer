package com.shlok.ezer.core.proactive

import com.shlok.ezer.core.engine.memory.SensitiveFilter

enum class ContactIdStrategy(val prefix: String) {
    
    Title("t"),
    
    KeyAndTitle("b"),
}

object ContactIdentity {
    
    data class Identity(val id: String, val name: String?)

    private val UNREAD_COUNT = Regex("\\s*[(\uFF08]\\s*[0-9]+\\+?\\s*new messages?\\s*[)\uFF09]$", RegexOption.IGNORE_CASE)
    private val LEGACY_UNREAD_COUNT = Regex("\\s*[(\uFF08]\\s*[0-9]+\\s*new messages?\\s*[)\uFF09]$", RegexOption.IGNORE_CASE)

    
    internal fun withoutUnreadCount(cleanTitle: String): String = UNREAD_COUNT.replace(cleanTitle, "")

    
    internal fun conversationName(title: String): String =
        NoticeFilter.cap(withoutUnreadCount(NoticeFilter.clean(title, 1_000)), LearnTuning.CONTACT_NAME_MAX).trim()

    private val TRAILING_COUNT = Regex("\\s*[(\uFF08]\\s*[0-9][0-9,.]*\\+?\\s*[)\uFF09]$")

    
    internal fun identityName(title: String): String {
        val full = withoutUnreadCount(NoticeFilter.clean(title, 1_000))
        return TopicPool.normalize(NoticeFilter.cap(TRAILING_COUNT.replace(full, ""), LearnTuning.CONTACT_NAME_MAX).trim())
    }

    
    fun of(packageName: String, key: String, title: String, strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): Identity? {
        val name = displayName(title)
        val material = when (strategy) {
            ContactIdStrategy.Title -> identityName(title).ifEmpty { return null }
            ContactIdStrategy.KeyAndTitle -> key + "\n" +
                TopicPool.normalize(LEGACY_UNREAD_COUNT.replace(NoticeFilter.clean(title, LearnTuning.TITLE_MAX), "")).ifEmpty { return null }
        }
        return Identity(strategy.prefix + NoticeDedup.idOf("contact\u0000$packageName\u0000$material"), name)
    }

    
    internal fun ofStored(packageName: String, name: String, strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): String? =
        if (strategy == ContactIdStrategy.Title) of(packageName, "", name, strategy)?.id else null

    
    fun displayName(title: String): String? {
        val full = withoutUnreadCount(NoticeFilter.clean(title, 1_000))
        if (full.isEmpty()) return null
        if (LearnText.sensitive(full)) return null
        return conversationName(title).ifEmpty { null }
    }
}
