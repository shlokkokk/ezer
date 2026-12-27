package com.shlok.ezer.core.engine.proactive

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

    val DROPPED_CATEGORIES: Set<String> = setOf(
        "progress",
        "transport",
        "service",
        "call",
        "alarm",
        "navigation",
        "stopwatch",
    )

    private val BIDI_AND_INVISIBLE = Regex("[\\u202A-\\u202E\\u2066-\\u2069\\u200E\\u200F\\u061C\\u00AD\\u180E\\u2060-\\u2064]")
    private val WS_AND_ZWSP = Regex("[\\s\\u200B-\\u200D\\uFEFF]+")
    private val APP_NAME_STRIP = Regex("[^\\p{L}\\p{M}\\p{N}._+&-]+")

    fun isSelf(pkg: String): Boolean = pkg.startsWith(SELF_PREFIX)

    fun decidePackage(pkg: String, whitelist: Set<String>, blocked: Set<String>): NoticeDecision = when {
        pkg !in whitelist -> NoticeDecision.NotWhitelisted
        isSelf(pkg) -> NoticeDecision.SelfPackage
        pkg in blocked -> NoticeDecision.AppBlocked
        else -> NoticeDecision.Keep
    }

    fun decide(record: NoticeRecord, whitelist: Set<String>, blocked: Set<String>): NoticeDecision {
        val pkgDecision = decidePackage(record.packageName, whitelist, blocked)
        if (pkgDecision != NoticeDecision.Keep) return pkgDecision

        if (isSensitive(record)) return NoticeDecision.AuthenticationSecret
        if (record.ongoing) return NoticeDecision.Ongoing
        if (record.groupSummary) return NoticeDecision.GroupSummary
        if (record.foregroundService) return NoticeDecision.ForegroundService
        if (!record.clearable) return NoticeDecision.NotClearable
        if (record.category != null && record.category.lowercase() in DROPPED_CATEGORIES) {
            return NoticeDecision.Category
        }
        if (record.title.isBlank() && record.text.isBlank()) return NoticeDecision.Blank
        return NoticeDecision.Keep
    }

    private fun isSensitive(record: NoticeRecord): Boolean {
        val fields = buildList {
            add(record.title)
            add(record.text)
            record.sender?.let(::add)
            record.conversationTitle?.let(::add)
            for (m in record.messages) {
                m.sender?.let(::add)
                add(m.text)
            }
        }
        if (fields.any { LearnText.sensitive(it) }) return true
        // Also check joined text for split secrets across title/text or consecutive messages.
        val joined = fields.filter { it.isNotBlank() }.joinToString(" ")
        return LearnText.sensitive(joined)
    }

    fun sanitize(record: NoticeRecord): NoticeRecord {
        val messages = record.messages
            .map { m ->
                NoticeMessage(
                    sender = m.sender?.let { clean(it, TITLE_MAX).ifEmpty { null } },
                    text = clean(m.text, TEXT_MAX),
                    atMs = m.atMs,
                )
            }
            .filter { it.text.isNotBlank() }
            .takeLast(MESSAGES_MAX)
        return record.copy(
            title = clean(record.title, TITLE_MAX),
            text = clean(record.text, TEXT_MAX),
            messages = messages,
            sender = record.sender?.let { clean(it, TITLE_MAX).ifEmpty { null } },
            conversationTitle = record.conversationTitle?.let { clean(it, TITLE_MAX).ifEmpty { null } },
        )
    }

    internal fun clean(raw: String, max: Int): String {
        if (raw.isEmpty()) return ""
        val sb = StringBuilder(raw.length)
        for (c in raw) {
            sb.append(if (Character.isISOControl(c)) ' ' else c)
        }
        val noBidi = BIDI_AND_INVISIBLE.replace(sb.toString(), "")
        val collapsed = WS_AND_ZWSP.replace(noBidi, " ").trim()
        return cap(collapsed, max)
    }

    fun appName(raw: String): String = clean(APP_NAME_STRIP.replace(raw, " "), APP_NAME_MAX)

    fun appName(raw: String, packageName: String): String = appName(raw).ifEmpty { packageName }

    internal fun cap(s: String, max: Int): String {
        if (max <= 0) return ""
        if (s.length <= max) return s
        val end = if (Character.isHighSurrogate(s[max - 1])) max - 1 else max
        return s.substring(0, end)
    }
}
