package com.shlok.ezer.core.engine.proactive

/** What makes two notifications the same contact. The first letter of an id says which rule made it. */
enum class ContactIdStrategy(val prefix: String) {
    Title("t"),

    /** The first rule, kept so that contacts and blocks from then still match. */
    KeyAndTitle("b"),
}

/**
 * Turns the title of a chat notification into a contact. The ids are saved on phones: a change to what goes into one makes Ezer forget every
 * contact, and brings back the ones the user removed.
 */
object ContactIdentity {
    /** [name] is null when the title cannot be shown, for example because a code is in it. */
    data class Identity(val id: String, val name: String?)

    private const val ROOM = 1_000
    private const val OPEN = "\\s*[(\uFF08]\\s*"
    private const val CLOSE = "\\s*[)\uFF09]$"

    /** "(3 new messages)", "(99+ new messages)". Some apps leave out the word "new". */
    private val NEW_MESSAGES = Regex("$OPEN[0-9]+\\+?\\s*(?:new )?messages?$CLOSE", RegexOption.IGNORE_CASE)

    /** The first rule knew only this form. */
    private val NEW_MESSAGES_FIRST = Regex("$OPEN[0-9]+\\s*new messages?$CLOSE", RegexOption.IGNORE_CASE)

    /** "(12)", "(1,204)", "(99+)": the number of members or messages */
    private val COUNT = Regex("$OPEN[0-9][0-9,.]*\\+?$CLOSE")

    internal fun withoutUnreadCount(cleanTitle: String): String = cleanTitle.replace(NEW_MESSAGES, "")

    private fun full(title: String): String = withoutUnreadCount(NoticeFilter.clean(title, ROOM))

    private fun short(name: String): String = NoticeFilter.cap(name, LearnTuning.CONTACT_NAME_MAX).trim()

    /** The name as it is shown. A count at the end stays, because it can be part of a name. */
    internal fun conversationName(title: String): String = short(full(title))

    /** The name as it is compared. Without any count, or a group would become a new contact with each new member. */
    internal fun identityName(title: String): String = TopicPool.normalize(short(full(title).replace(COUNT, "")))

    fun of(packageName: String, key: String, title: String, strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): Identity? {
        val name = when (strategy) {
            ContactIdStrategy.Title -> identityName(title)
            ContactIdStrategy.KeyAndTitle ->
                TopicPool.normalize(NoticeFilter.clean(title, LearnTuning.TITLE_MAX).replace(NEW_MESSAGES_FIRST, ""))
        }
        if (name.isEmpty()) return null
        val told = if (strategy == ContactIdStrategy.KeyAndTitle) "$key\n$name" else name
        return Identity(strategy.prefix + NoticeDedup.idOf(listOf("contact", packageName, told).joinToString("\u0000")), displayName(title))
    }

    /** The id of a saved contact of which only the name is left. The first rule needs more than that. */
    internal fun ofStored(packageName: String, name: String, strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): String? = when (strategy) {
        ContactIdStrategy.Title -> of(packageName, "", name, strategy)?.id
        ContactIdStrategy.KeyAndTitle -> null
    }

    /** The whole title is searched for secrets before it is cut, or the cut could hide one. */
    fun displayName(title: String): String? =
        full(title).takeUnless { it.isEmpty() || LearnText.sensitive(it) }?.let(::short)?.ifEmpty { null }
}
