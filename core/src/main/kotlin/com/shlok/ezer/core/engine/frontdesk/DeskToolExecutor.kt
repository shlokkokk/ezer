package com.shlok.ezer.core.engine.frontdesk

import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.talk.QuoteMessage
import com.shlok.ezer.core.engine.model.ModelName
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.net.scalar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The same words again within this time are the model calling twice, not the user asking twice. */
const val DISPATCH_DEDUPE_MS = 30_000L

/**
 * Runs the calls of [DeskTools]. A task only ever gets words the user really said, see [DeskWords]: the model may not start or stop
 * something by itself.
 */
class DeskToolExecutor(
    private val tasks: DeskTaskPort,
    private val ledger: DeskLedger,
    private val words: DeskWords,
    private val clock: () -> Long,
    private val conversationId: String,
    private val onDispatched: (DeskTaskEntry) -> Unit = {},
) {
    private val starting = Mutex()

    private class Refused(val status: JsonObject) : Exception(null, null, false, false)

    suspend fun execute(name: String, args: JsonObject): JsonObject = answering {
        when (name) {
            DeskTools.DISPATCH -> dispatch(args)
            DeskTools.ADD -> {
                val task = task(args)
                val with = withResult(args, said(args))
                with.noted(accepted(tasks.steer(task, with.words)))
            }
            DeskTools.ANSWER -> accepted(tasks.answer(task(args), said(args)))
            // The wish to stop has to be in the last thing the user said.
            DeskTools.CANCEL -> task(args).let { task -> checked(args, words::saidNow); accepted(tasks.cancel(task)) }
            DeskTools.READ_RESULT -> read(task(args))
            else -> status("unsupported")
        }
    }

    /** Starts a task with files the user attached to [typed]. Sending the same words with another file is a new wish, so nothing is held back here. */
    suspend fun dispatchWithFiles(typed: String, title: String, prepare: suspend (child: String) -> String?): JsonObject = answering {
        val said = if (typed.isBlank()) typed else words.said(typed) ?: throw Refused(NOT_SAID)
        started(tasks.dispatchWithFiles(conversationId, prepare), title.trim().ifEmpty { said }, said, clock())
    }

    private suspend fun dispatch(args: JsonObject): JsonObject {
        val said = said(args)
        val title = ModelName.accept(args.scalar("title"), ModelName.Task) ?: said.trim().lineSequence().first().takeWhole(TITLE_FROM_WORDS)
        return starting.withLock {
            val now = clock()
            val twice = ledger.find(said, since = now - DISPATCH_DEDUPE_MS)?.takeIf { stateOf(it.taskId).let { s -> s != null && s !is TaskState.Terminal } }
            if (twice != null) return@withLock status("already_dispatched") { put("task_id", twice.taskId) }
            val with = withResult(args, said)
            val outcome = tasks.dispatch(with.words, args.scalar("note").orEmpty(), conversationId, resultOf = with.attached)
            val status = started(outcome, title, said, now)
            if (outcome is DispatchOutcome.Failed) status else with.noted(status)
        }
    }

    private fun started(outcome: DispatchOutcome, title: String, said: String, now: Long): JsonObject {
        val (id, status) = when (outcome) {
            is DispatchOutcome.Failed -> return failed(outcome.reason)
            is DispatchOutcome.Started -> outcome.taskId to status("started") { put("task_id", outcome.taskId) }
            is DispatchOutcome.Queued -> outcome.taskId to status("queued") { put("task_id", outcome.taskId); put("position", outcome.position) }
        }
        val entry = DeskTaskEntry(id, title, said, now)
        ledger.add(entry)
        // It runs. Whatever goes wrong with its card must not tell the model that it does not, or it is started again.
        runCatching { tasks.named(id, title) }
        runCatching { onDispatched(entry) }
        return status
    }

    private suspend fun read(task: String): JsonObject {
        val answer = answerOf(task)
        val documents = withContext(Dispatchers.IO) { tasks.documents(task) }
        if (answer == null && documents.isEmpty()) return status("no_result")
        return status("ok") {
            answer?.let { put("text", it) }
            if (documents.isNotEmpty()) put("documents", JsonArray(documents.map { d -> buildJsonObject { put("name", d.name); d.text?.let { put("text", it) } } }))
        }
    }

    /** The words for a task, with the result of an earlier one quoted before them when the model asked for that. */
    private class WithResult(val words: String, val attached: String? = null, private val note: String? = null) {
        fun noted(status: JsonObject): JsonObject = if (note == null) status else buildJsonObject {
            status.forEach { (key, value) -> put(key, value) }
            put(DeskTools.RESULT_OF, note)
        }
    }

    private fun withResult(args: JsonObject, said: String): WithResult {
        val task = args.scalar(DeskTools.RESULT_OF)?.trim()?.ifEmpty { null } ?: return WithResult(said)
        val answer = task.takeIf { ledger.get(it) != null }?.let(::answerOf) ?: return WithResult(said, note = "not_found")
        val quote = QuoteMessage.Quote(QuoteMessage.From.Ezer, answer)
        return WithResult(QuoteMessage.compose(quote, said, max = Int.MAX_VALUE), attached = task, note = "attached")
    }

    private fun stateOf(task: String): TaskState? = tasks.state(task)?.value

    private fun answerOf(task: String): String? = (stateOf(task) as? TaskState.Succeeded)?.answer?.trim()?.ifEmpty { null }

    // What every call has to have

    private fun task(args: JsonObject): String = args.scalar("task_id")?.takeIf { ledger.get(it) != null } ?: throw Refused(status("unknown_task"))

    private fun said(args: JsonObject): String = checked(args, words::said)

    private fun checked(args: JsonObject, check: (String) -> String?): String =
        args.scalar("words")?.takeIf(String::isNotBlank)?.let(check)?.takeIf(String::isNotBlank) ?: throw Refused(NOT_SAID)

    // Answers

    /** The model always gets an answer it can go on with. */
    private inline fun answering(run: () -> JsonObject): JsonObject = try {
        run()
    } catch (e: Refused) {
        e.status
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        failed(e.message ?: e::class.simpleName ?: "error")
    }

    private fun accepted(yes: Boolean): JsonObject = status(if (yes) "ok" else "not_accepted")

    private companion object {
        const val TITLE_FROM_WORDS = 80
        val NOT_SAID = status("rejected") { put("reason", "words_not_verified") }

        fun failed(reason: String): JsonObject = status("failed") { put("reason", reason) }

        inline fun status(value: String, more: JsonObjectBuilder.() -> Unit = {}): JsonObject = buildJsonObject {
            put("status", value)
            more()
        }
    }
}
