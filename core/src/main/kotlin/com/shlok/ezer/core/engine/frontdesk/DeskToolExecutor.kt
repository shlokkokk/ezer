package com.shlok.ezer.core.engine.frontdesk

import com.shlok.ezer.core.agent.QuoteMessage
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.model.ModelName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

const val DISPATCH_DEDUPE_MS: Long = 30_000L

class DeskToolExecutor(
    private val tasks: DeskTaskPort,
    private val ledger: DeskLedger,
    private val words: DeskWords,
    private val clock: () -> Long,
    @Suppress("unused") private val conversationId: String,
    private val onDispatched: (DeskTaskEntry) -> Unit = {},
) {
    private val dispatching = Mutex()

    suspend fun execute(name: String, args: JsonObject): JsonObject = when (name) {
        DeskTools.DISPATCH -> dispatch(args)
        DeskTools.ADD -> add(args)
        DeskTools.ANSWER -> answer(args)
        DeskTools.CANCEL -> cancel(args)
        DeskTools.READ_RESULT -> readResult(args)
        else -> statusJson("unsupported")
    }

    suspend fun dispatchWithFiles(
        typed: String,
        title: String,
        prepare: suspend (String) -> String?,
    ): JsonObject = dispatching.withLock {
        val now = clock()
        val key = typed.trim()
        if (key.isNotEmpty()) {
            val existing = ledger.find(key, now - DISPATCH_DEDUPE_MS)
            if (existing != null && !isFinished(existing.taskId)) {
                return@withLock buildJsonObject {
                    put("status", "already_dispatched")
                    put("task_id", existing.taskId)
                }
            }
        }
        val fallbackTitle = if (key.length <= 40) key else {
            val end = if (Character.isHighSurrogate(key[39])) 39 else 40
            key.substring(0, end)
        }
        val cleanTitle = ModelName.accept(title, ModelName.Title) ?: fallbackTitle.ifEmpty { "Task" }
        val outcome = try {
            tasks.dispatchWithFiles(conversationId, prepare)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            return@withLock buildJsonObject {
                put("status", "failed")
                put("reason", e.message?.takeIf { it.isNotBlank() } ?: "dispatch_error")
            }
        }
        recordOutcome(outcome, cleanTitle, key, now)
    }

    private suspend fun dispatch(args: JsonObject): JsonObject = dispatching.withLock {
        val fragment = args.scalar("words") ?: return@withLock rejectedWords()
        val verified = words.said(fragment)?.takeIf { it.isNotBlank() } ?: return@withLock rejectedWords()
        val now = clock()
        val existing = ledger.find(verified, now - DISPATCH_DEDUPE_MS)
        if (existing != null && !isFinished(existing.taskId)) {
            return@withLock buildJsonObject {
                put("status", "already_dispatched")
                put("task_id", existing.taskId)
            }
        }
        val rawTitle = args.scalar("title")
        // Use verified words as fallback, never unverified raw fragment.
        val title = ModelName.accept(rawTitle, ModelName.Title) ?: verified.trim()
        val note = args.scalar("note")
        val refId = args.scalar(DeskTools.RESULT_OF)
        val composedNote = composeResultOf(refId, note)
        val missingRef = refId != null && composedNote == null
        val outcome = try {
            tasks.dispatch(
                words = verified,
                note = composedNote ?: note.orEmpty(),
                parentConversation = conversationId,
                resultOf = if (missingRef) null else refId,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            return@withLock buildJsonObject {
                put("status", "failed")
                put("reason", e.message?.takeIf { it.isNotBlank() } ?: "dispatch_error")
            }
        }
        val base = recordOutcome(outcome, title, verified, now)
        if (missingRef) {
            buildJsonObject {
                base.forEach { (k, v) -> put(k, v) }
                put(DeskTools.RESULT_OF, "not_found")
            }
        } else {
            base
        }
    }

    private fun recordOutcome(
        outcome: DispatchOutcome,
        title: String,
        wordsText: String,
        now: Long,
    ): JsonObject = when (outcome) {
        is DispatchOutcome.Started -> {
            val entry = DeskTaskEntry(outcome.taskId, title, wordsText, now)
            ledger.add(entry)
            safeNamed(outcome.taskId, title)
            safeOnDispatched(entry)
            buildJsonObject {
                put("status", "started")
                put("task_id", outcome.taskId)
            }
        }
        is DispatchOutcome.Queued -> {
            val entry = DeskTaskEntry(outcome.taskId, title, wordsText, now)
            ledger.add(entry)
            safeNamed(outcome.taskId, title)
            safeOnDispatched(entry)
            buildJsonObject {
                put("status", "queued")
                put("task_id", outcome.taskId)
                put("position", outcome.position)
            }
        }
        is DispatchOutcome.Failed -> buildJsonObject {
            put("status", "failed")
            put("reason", outcome.reason.ifBlank { "dispatch_error" })
        }
    }

    private fun safeNamed(taskId: String, title: String) {
        try {
            tasks.named(taskId, title)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            // Naming is best-effort once a task has already started.
        }
    }

    private fun safeOnDispatched(entry: DeskTaskEntry) {
        try {
            onDispatched(entry)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            // Callback failure must not report a started task as failed.
        }
    }

    private fun add(args: JsonObject): JsonObject {
        val taskId = args.scalar("task_id") ?: return statusJson("unknown_task")
        if (ledger.get(taskId) == null) return statusJson("unknown_task")
        val fragment = args.scalar("words") ?: return rejectedWords()
        val verified = words.said(fragment)?.takeIf { it.isNotBlank() } ?: return rejectedWords()
        val refId = args.scalar(DeskTools.RESULT_OF)
        val composed = composeResultOf(refId, verified)
        val missingRef = refId != null && composed == null
        val accepted = try {
            tasks.steer(taskId, composed ?: verified)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            return failedJson(e, "steer_error")
        }
        if (!accepted) return statusJson("not_accepted")
        return buildJsonObject {
            put("status", "accepted")
            put("task_id", taskId)
            if (missingRef) put(DeskTools.RESULT_OF, "not_found")
        }
    }

    private fun answer(args: JsonObject): JsonObject {
        val taskId = args.scalar("task_id") ?: return statusJson("unknown_task")
        if (ledger.get(taskId) == null) return statusJson("unknown_task")
        val fragment = args.scalar("words") ?: return rejectedWords()
        val verified = words.said(fragment)?.takeIf { it.isNotBlank() } ?: return rejectedWords()
        val accepted = try {
            tasks.answer(taskId, verified)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            return failedJson(e, "answer_error")
        }
        return if (accepted) {
            buildJsonObject {
                put("status", "accepted")
                put("task_id", taskId)
            }
        } else {
            statusJson("not_accepted")
        }
    }

    private fun cancel(args: JsonObject): JsonObject {
        val taskId = args.scalar("task_id") ?: return statusJson("unknown_task")
        if (ledger.get(taskId) == null) return statusJson("unknown_task")
        val fragment = args.scalar("words") ?: return rejectedWords()
        // cancel_task strictly checks words from the current utterance only.
        val verified = words.saidNow(fragment)?.takeIf { it.isNotBlank() } ?: return rejectedWords()
        val accepted = try {
            tasks.cancel(taskId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            return failedJson(e, "cancel_error")
        }
        return if (accepted) {
            buildJsonObject {
                put("status", "cancelled")
                put("task_id", taskId)
            }
        } else {
            statusJson("not_accepted")
        }
    }

    private suspend fun readResult(args: JsonObject): JsonObject {
        val taskId = args.scalar("task_id") ?: return statusJson("unknown_task")
        if (ledger.get(taskId) == null) return statusJson("unknown_task")
        val succeeded = safeState(taskId) as? TaskState.Succeeded
        val docs = try {
            withContext(Dispatchers.IO) { tasks.documents(taskId) }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            return failedJson(e, "read_error")
        }
        val answer = succeeded?.answer?.takeIf { it.isNotBlank() }
        if (answer == null && docs.isEmpty()) return statusJson("no_result")
        return buildJsonObject {
            put("status", "ok")
            put("task_id", taskId)
            if (answer != null) put("answer", answer)
            if (docs.isNotEmpty()) {
                put("documents", JsonArray(docs.map { doc ->
                    buildJsonObject {
                        put("name", doc.name)
                        put("text", doc.text)
                    }
                }))
            }
        }
    }

    private fun composeResultOf(refId: String?, body: String?): String? {
        if (refId.isNullOrBlank()) return null
        if (ledger.get(refId) == null) return null
        val succeeded = safeState(refId) as? TaskState.Succeeded ?: return null
        val answer = succeeded.answer.takeIf { it.isNotBlank() } ?: return null
        return QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Ezer, answer), body.orEmpty())
    }

    private fun isFinished(taskId: String): Boolean = safeState(taskId) is TaskState.Terminal

    private fun safeState(taskId: String): TaskState? = try {
        tasks.state(taskId)?.value
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Exception) {
        null
    }

    private fun failedJson(e: Exception, fallback: String): JsonObject = buildJsonObject {
        put("status", "failed")
        put("reason", e.message?.takeIf { it.isNotBlank() } ?: fallback)
    }

    private fun statusJson(status: String): JsonObject = buildJsonObject {
        put("status", status)
    }

    private fun rejectedWords(): JsonObject = buildJsonObject {
        put("status", "rejected")
        put("reason", "words_not_verified")
    }

    private fun JsonObject.scalar(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
}
