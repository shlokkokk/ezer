package com.shlok.ezer.core.person

import com.shlok.ezer.core.engine.run.ChannelCommands
import kotlinx.serialization.Serializable

/**
 * A message that was not sent because it was not clear who [said] is, while nobody was there to ask. It stays open until the user answers:
 * first who is meant, then whether it should still go out, because by then it may be hours later.
 */
@Serializable
data class OpenPerson(
    val said: String, val app: String, val text: String, val people: List<Person>, val similar: Boolean = false,
    /** What the plan was asked to do, and where. */
    val goal: String = "", val threadId: String = "", val triggerId: String? = null,
    val at: Long = 0, val chosen: Person? = null,
) {
    /** The same plan asks about the same name only once, however often it runs. */
    val id: String get() = listOf(triggerId ?: threadId, said.lowercase(), app).joinToString("|")

    fun openAt(now: Long): Boolean = now - at in -CLOCK_SLACK..STAYS_OPEN

    /** Over a chat channel a bare "1" can mean something else after a while. */
    fun answersInChat(now: Long): Boolean = now - at in -CLOCK_SLACK..IN_CHAT

    /** What [reply] says about it. Null when it is about something else. */
    fun read(reply: String): Answer? {
        val words = reply.trim().trimEnd('.', '!')
        if (words.lowercase() in NO) return Answer.Drop
        if (chosen != null) return if (ChannelCommands.isApproval(words) || words.lowercase() in YES) Answer.Send(chosen) else null
        return RightPerson.picked(words, people)?.let(Answer::Who)
    }

    sealed interface Answer {
        data class Who(val person: Person) : Answer
        data class Send(val person: Person) : Answer
        data object Drop : Answer
    }

    private companion object {
        const val STAYS_OPEN = 7L * 24 * 60 * 60 * 1000
        const val IN_CHAT = 24L * 60 * 60 * 1000
        const val CLOCK_SLACK = 60L * 60 * 1000
        val YES = setOf("yes", "send", "send it", "send now", "ok")
        val NO = setOf("no", "none", "none of these", "0", "don't send", "dont send", "do not send")
    }
}
