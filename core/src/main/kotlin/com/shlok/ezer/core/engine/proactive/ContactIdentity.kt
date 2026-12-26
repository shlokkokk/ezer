package com.shlok.ezer.core.engine.proactive

import java.security.MessageDigest

enum class ContactIdStrategy(val prefix: String) {
    Title("t"),
    KeyAndTitle("b"),
}

object ContactIdentity {
    data class Identity(val id: String, val name: String?)

    private val UNREAD_WORDS = Regex("[(\\uFF08]\\s*\\d+\\s+(?:new\\s+)?messages?\\s*[)\\uFF09]\\s*$", RegexOption.IGNORE_CASE)
    private val TRAILING_COUNT = Regex("[(\\uFF08]\\s*\\d+\\s*[)\\uFF09]\\s*$")
    private val SPACES = Regex("\\s+")
    private const val HEX = "0123456789abcdef"

    internal fun withoutUnreadCount(title: String): String {
        var s = title.trim()
        s = UNREAD_WORDS.replace(s, "").trim()
        s = TRAILING_COUNT.replace(s, "").trim()
        return s
    }

    internal fun conversationName(title: String): String =
        NoticeFilter.clean(withoutUnreadCount(title), LearnTuning.CONTACT_NAME_MAX)

    internal fun identityName(title: String): String =
        SPACES.replace(conversationName(title).lowercase(), " ").trim()

    fun of(
        packageName: String,
        key: String,
        title: String,
        strategy: ContactIdStrategy = LearnTuning.CONTACT_ID,
    ): Identity? {
        val norm = identityName(title)
        if (norm.isEmpty()) return null
        val material = when (strategy) {
            ContactIdStrategy.Title -> "$packageName\u0000$norm"
            ContactIdStrategy.KeyAndTitle -> "$packageName\u0000$key\u0000$norm"
        }
        val id = strategy.prefix + hash16(material)
        return Identity(id, displayName(title))
    }

    internal fun ofStored(
        packageName: String,
        name: String,
        strategy: ContactIdStrategy = LearnTuning.CONTACT_ID,
    ): String? {
        val norm = identityName(name)
        if (norm.isEmpty()) return null
        val material = "$packageName\u0000$norm"
        return strategy.prefix + hash16(material)
    }

    fun displayName(title: String): String? {
        val stripped = UNREAD_WORDS.replace(title.trim(), "").trim()
        val name = NoticeFilter.clean(stripped, LearnTuning.CONTACT_NAME_MAX)
        if (name.isEmpty() || LearnText.sensitive(name)) return null
        return name
    }

    private fun hash16(s: String): String {
        val md = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(16)
        for (i in 0 until 8) {
            val v = md[i].toInt() and 0xFF
            sb.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return sb.toString()
    }
}
