package com.shlok.ezer.core.engine.frontdesk

import com.shlok.ezer.core.agent.Turn
import kotlinx.serialization.json.JsonObject

/** What a brain can do while it replies. */
interface ReplyContext {
    /** The next piece of the reply. In a call it is spoken right away. */
    suspend fun say(delta: String)

    /** Null when no result came. */
    suspend fun callTool(name: String, arguments: JsonObject): JsonObject?

    /** The model is asked once more for the same reply. What it says from now on, if anything, takes the place of what it said before. */
    suspend fun nextRound() {}
}

/** The one who talks with the user, in a chat or a call, while the tasks run. */
interface DeskBrain {
    /** Answers the user. Cancelled when the user speaks again. */
    suspend fun reply(userText: String, ctx: ReplyContext)

    /** The result of a tool whose reply was cancelled before it came. */
    suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext)

    /** News the user did not ask for, such as a task that ended. */
    suspend fun notice(text: String, ctx: ReplyContext)

    /** The assistant said this without the brain: a greeting, or a goodbye. */
    fun remember(assistantText: String)

    /** The user said this, and the brain is not asked to answer. */
    fun heard(userText: String) {}

    /** What was said before. Only counts while nothing was said yet. */
    fun seed(prior: List<Turn>)
}
