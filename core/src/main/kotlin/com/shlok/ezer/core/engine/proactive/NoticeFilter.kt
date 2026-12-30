package com.shlok.ezer.core.engine.proactive

import java.util.Locale

/** What happens to a notification: [Keep], or the first reason not to take it in. */
enum class NoticeDecision {
    Keep,
    NotWhitelisted,
    SelfPackage,
    AppBlocked,
    Ongoing,
    GroupSummary,
    ForegroundService,
    NotClearable,
    Category,
    Blank,
    AuthenticationSecret,
}

object NoticeFilter {
    const val SELF_PREFIX = "com.shlok.ezer"
    const val TITLE_MAX = 200
    const val TEXT_MAX = 2_000
    const val MESSAGES_MAX = 20
    const val APP_NAME_MAX = 40

    /** Things that show a state, not news. */
    val DROPPED_CATEGORIES: Set<String> = setOf("progress", "transport", "service", "call", "alarm", "navigation", "stopwatch")

    fun isSelf(packageName: String): Boolean = packageName.startsWith(SELF_PREFIX)

    fun decidePackage(packageName: String, whitelist: Set<String>, blocked: Set<String>): NoticeDecision = when {
        packageName !in whitelist -> NoticeDecision.NotWhitelisted
        isSelf(packageName) -> NoticeDecision.SelfPackage
        packageName in blocked -> NoticeDecision.AppBlocked
        else -> NoticeDecision.Keep
    }

    fun decide(record: NoticeRecord, whitelist: Set<String>, blocked: Set<String>): NoticeDecision =
        decidePackage(record.packageName, whitelist, blocked).takeIf { it != NoticeDecision.Keep } ?: when {
            holdsSecret(record) -> NoticeDecision.AuthenticationSecret
            record.ongoing -> NoticeDecision.Ongoing
            record.groupSummary -> NoticeDecision.GroupSummary
            record.foregroundService -> NoticeDecision.ForegroundService
            !record.clearable -> NoticeDecision.NotClearable
            record.category?.lowercase(Locale.ROOT) in DROPPED_CATEGORIES -> NoticeDecision.Category
            record.title.isBlank() && record.text.isBlank() -> NoticeDecision.Blank
            else -> NoticeDecision.Keep
        }

    /** What was said is read in one go, because a code can come in two parts. Names are looked at one by one. */
    internal fun holdsSecret(r: NoticeRecord): Boolean {
        val said = (listOf(r.title, r.text) + r.messages.map(NoticeMessage::text)).joinToString(" ")
        val names = (listOf(r.sender, r.conversationTitle) + r.messages.map(NoticeMessage::sender)).filterNotNull().toSet()
        return LearnText.sensitive(said) || names.any(LearnText::sensitive)
    }

    /** Takes out what cannot be seen and cuts to size. */
    fun sanitize(record: NoticeRecord): NoticeRecord {
        fun name(s: String?) = s?.let { clean(it, TITLE_MAX) }?.ifEmpty { null }
        return record.copy(
            title = clean(record.title, TITLE_MAX),
            text = clean(record.text, TEXT_MAX),
            conversationTitle = name(record.conversationTitle),
            messages = record.messages.map { it.copy(sender = name(it.sender), text = clean(it.text, TEXT_MAX)) }
                .filter { it.text.isNotEmpty() }.takeLast(MESSAGES_MAX),
        )
    }

    /** Signs that turn the reading direction or show nothing. Joiners stay: Hindi, Persian and many emoji need them. */
    private val HIDDEN = Regex("[\\u00AD\\u061C\\u180E\\u200E\\u200F\\u202A-\\u202E\\u2060-\\u2064\\u2066-\\u2069]")
    private val SPACES = Regex("[\\s\\p{Z}\\u200B\\uFEFF\\p{Cc}]+")

    internal fun clean(s: String, max: Int): String = cap(s.replace(HIDDEN, "").replace(SPACES, " ").trim(), max)

    /** An app chooses its own name, so signs that could end a quote or a tag in a prompt are taken out. */
    fun appName(raw: String): String = clean(raw.replace(APP_NAME_MARKUP, " "), APP_NAME_MAX)

    private val APP_NAME_MARKUP = Regex("[<>\\[\\]{}\"'`:,;]")

    fun appName(raw: String, packageName: String): String = appName(raw).ifEmpty { packageName }

    /** Cuts without splitting an emoji in half. */
    internal fun cap(s: String, max: Int): String = when {
        s.length <= max -> s
        max > 0 && s[max - 1].isHighSurrogate() -> s.substring(0, max - 1)
        else -> s.substring(0, max)
    }
}
