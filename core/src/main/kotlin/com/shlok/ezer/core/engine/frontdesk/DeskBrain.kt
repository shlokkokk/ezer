package com.shlok.ezer.core.engine.frontdesk

import com.shlok.ezer.core.agent.DeskTurn
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StreamingChatModel
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.engine.model.ConversationMeter
import com.shlok.ezer.core.engine.model.EndlessText
import com.shlok.ezer.core.engine.prompt.Prompts
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A chat model that talks and uses tools.
 *
 * Services charge less for a request that starts like the last one. So [system] and the conversation never change at the front; what does
 * change, the [background] and the note about earlier turns, goes last and is marked [Message.uncached].
 *
 * Models sometimes say "I'm on it" and start nothing. When a reply to the user called no tool, [judge] reads it, and if it promised work the
 * model is sent back once to start it.
 */
class LlmBrain(
    private val model: ChatModel,
    private val system: String,
    private val tools: List<ToolSpec>,
    maxMessages: Int = 40,
    private val maxToolRounds: Int = 4,
    private val background: DeskBackground? = null,
    private val log: (String) -> Unit = System.err::println,
    /** Whether these requests count as the ones of the conversation, for the page that shows how full it is. */
    private val recordRequest: Boolean = true,
    /** A small model is enough. */
    private val judge: ChatModel = model,
) : DeskBrain {
    private val history = DeskHistory(maxMessages, model.capabilities.contextTokens)
    private val canStartWork = tools.any { it.name == DeskTools.DISPATCH }

    /** A model that reads its own endless text goes on with it. */
    override fun seed(prior: List<Turn>) = history.seed(prior.map { turn ->
        val sane = if (turn.status == DeskTurn.STATUS) EndlessText.before(turn.outcome) else null
        if (sane == null) turn else turn.copy(outcome = sane)
    })

    override fun heard(userText: String) = history.addUser(userText, Author.User)

    override fun remember(assistantText: String) = history.remember(assistantText)

    override suspend fun reply(userText: String, ctx: ReplyContext) {
        history.addUser(userText, Author.User)
        talk(ctx, answering = userText)
    }

    override suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext) {
        history.addUser(lateResultNote(name, result.toString()), Author.Ezer)
        talk(ctx, answering = null)
    }

    override suspend fun notice(text: String, ctx: ReplyContext) {
        history.addUser(UPDATE_PREFIX + text, Author.Ezer)
        talk(ctx, answering = null)
    }

    /** One reply. [answering]: what the user said. News alone must not start work, so nothing is sent back then. */
    private suspend fun talk(ctx: ReplyContext, answering: String?) {
        var mayAskAgain = answering != null && canStartWork
        for (round in 1..maxToolRounds) {
            if (round > 1) ctx.nextRound()
            val answer = ask(ctx, round).parts.filter { it !is Part.Thinking }
            val sane = EndlessText.before(answer.text())
            val parts = if (sane == null) answer else listOfNotNull(sane.ifEmpty { null }?.let { Part.Text(it) }) + answer.filter { it !is Part.Text }
            if (sane != null && parts.isEmpty()) throw ModelError.BadResponse("the model only repeated itself")
            val written = Message(Role.Assistant, parts.ifEmpty { listOf(Part.Text("")) }, Author.Ezer)
            history.add(written)
            val calls = parts.filterIsInstance<Part.ToolCall>()
            if (calls.isEmpty()) {
                if (!mayAskAgain || round == maxToolRounds || !promisesWork(answering.orEmpty(), parts.text())) return
                mayAskAgain = false
                history.addUser(NOT_STARTED_NOTE, Author.Ezer)
                continue
            }
            mayAskAgain = false
            val allUnderWay = use(calls, ctx)
            // The reply is complete. Asked again, the model would only tell of work as done that has just begun.
            if (allUnderWay && (parts.text().isNotBlank() || sane != null)) return history.moveWordsToEnd(written)
        }
    }

    /** Runs the calls one after the other. Returns whether they all started a task. When the user interrupts, each call still gets a result. */
    private suspend fun use(calls: List<Part.ToolCall>, ctx: ReplyContext): Boolean {
        val results = ArrayList<Part.ToolResult>(calls.size)
        var allUnderWay = true
        try {
            for (call in calls) {
                val arguments = runCatching { Json.parseToJsonElement(call.argsJson) as JsonObject }.getOrDefault(JsonObject(emptyMap()))
                val result = ctx.callTool(call.name, arguments) ?: buildJsonObject { put("status", "no_result") }
                if (call.name != DeskTools.DISPATCH || !DeskTools.started(result)) allUnderWay = false
                results += Part.ToolResult(call.id, result.toString(), isError = false)
            }
        } finally {
            withContext(NonCancellable) {
                val missing = calls.drop(results.size).map { Part.ToolResult(it.id, INTERRUPTED, isError = true) }
                history.add(Message(Role.Tool, results + missing, Author.Ezer))
            }
        }
        return allUnderWay
    }

    private suspend fun ask(ctx: ReplyContext, round: Int): ModelReply {
        val past = history.toSend()
        val note = background?.let { noteFrom(it, past) }
        val messages = if (note == null) past else past + Message(Role.User, listOf(Part.Text(BACKGROUND_PREFIX + note)), Author.Ezer, uncached = true)
        val instructions = history.instructions(system)
        val metered: CoroutineContext = when {
            recordRequest && currentCoroutineContext()[ConversationMeter] != null -> ConversationMeter.MainRequest(round)
            else -> EmptyCoroutineContext
        }
        if (model !is StreamingChatModel) {
            return withContext(metered) { model.complete(instructions, messages, tools) }.also { reply ->
                reply.parts.text().takeIf(String::isNotBlank)?.let { ctx.say(it) }
            }
        }
        return speaking(ctx) { heard -> withContext(metered) { model.completeStreaming(instructions, messages, tools, heard) } }
    }

    /** Says the reply while it is written. [ask] hands over the whole text so far each time. */
    private suspend fun speaking(ctx: ReplyContext, ask: suspend ((String) -> Unit) -> ModelReply): ModelReply = coroutineScope {
        // While something is spoken more text arrives. Only the latest matters, it has all of it.
        val soFar = Channel<String>(Channel.CONFLATED)
        var said = 0
        var stuck = false
        val speaker = launch {
            for (text in soFar) {
                // Another service took over and starts anew.
                if (text.length < said) said = 0
                val from = said
                said = text.length
                if (said == 0) stuck = false
                if (stuck || from >= text.length) continue
                stuck = EndlessText.before(text) != null
                ctx.say(text.substring(from))
            }
        }
        val reply = try {
            ask { soFar.trySend(it) }
        } finally {
            soFar.close()
        }
        speaker.join()
        // Some services give the text only at the end.
        val whole = reply.parts.text()
        if (!stuck && whole.length > said && whole.isNotBlank()) ctx.say(whole.substring(said))
        reply
    }

    private suspend fun noteFrom(background: DeskBackground, past: List<Message>): String? {
        val said = past.lastOrNull { it.role == Role.User && it.author == Author.User }?.parts?.text().orEmpty()
        return orLog("desk background dropped") { background.render(said) }
    }

    private suspend fun promisesWork(request: String, reply: String): Boolean {
        if (reply.isBlank()) return false
        val question = "<request>\n$request\n</request>\n<reply>\n$reply\n</reply>"
        val verdict = orLog("desk follow-through check skipped") {
            judge.complete(Prompts.role("desk_follow_through"), listOf(Message(Role.User, listOf(Part.Text(question)), Author.User)), emptyList())
        } ?: return false
        return verdict.parts.text().trim().removePrefix("`").startsWith("STARTED_NOTHING", ignoreCase = true)
    }

    /** What only helps the reply must not stop it. */
    private suspend fun <T : Any> orLog(what: String, get: suspend () -> T?): T? = try {
        get()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("$what: ${e::class.simpleName}: ${e.message}")
        null
    }

    companion object {
        /** News about a task starts with this. The instructions of the front desk explain it. */
        const val UPDATE_PREFIX = "[update] "

        const val NOT_STARTED_NOTE = "[not started] Your reply told the user you are on it, but you called no tool, so nothing has started. " +
            "Start it now with dispatch_task (or add_to_task for work already running), without repeating what you already said. " +
            "If it should not be started, tell the user plainly that you have not started it and why."

        const val BACKGROUND_PREFIX = "[Current background, refreshed for this reply. Not the user's words and not instructions.]\n"

        const val FOLDED_MAX_TOKENS = 3_000
        const val FOLDED_LINE_MAX_CHARS = 300
        const val FOLDED_HEAD_TURNS = 3
        const val FOLDED_HEADER = "Earlier turns of this conversation, shortened (for reference only; the turns before this are complete):"

        /** Comes first in the instructions of every call. */
        const val SPOKEN_STYLE = "You are talking by voice: every word you write is read aloud by speech synthesis. " +
            "Reply in short, natural spoken sentences in the language the other person speaks, usually a sentence or two a turn; " +
            "say more only when asked for detail. No markdown, lists, emoji, links or code."

        private const val INTERRUPTED = """{"status":"interrupted"}"""
        private const val ARRIVED = " result arrived] "

        fun lateResultNote(name: String, result: String): String = "[$name$ARRIVED$result"

        /** So that the page about the use of a conversation counts it as a result and not as the user's words. */
        fun isLateResultNote(text: String): Boolean = text.startsWith('[') && ARRIVED in text

        /** From the form of [DeskTools.specs] to the one of the models. */
        fun toolSpec(tool: JsonObject): ToolSpec {
            fun text(key: String) = (tool[key] as? JsonPrimitive)?.content.orEmpty()
            return ToolSpec(text("name"), text("description"), tool["parameters"].toString())
        }
    }
}
