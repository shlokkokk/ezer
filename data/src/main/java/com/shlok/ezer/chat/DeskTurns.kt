package com.shlok.ezer.chat

import com.shlok.ezer.contracts.SharedFile
import com.shlok.ezer.core.engine.model.EndlessText
import com.shlok.ezer.core.agent.FailureCode
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.end.FailureTexts
import com.shlok.ezer.core.engine.agent.talk.DeskTurn
import com.shlok.ezer.core.engine.agent.talk.UserWords
import com.shlok.ezer.core.engine.frontdesk.DeskBrain
import com.shlok.ezer.core.engine.frontdesk.DeskToolExecutor
import com.shlok.ezer.core.engine.frontdesk.DeskTools
import com.shlok.ezer.core.engine.frontdesk.DeskWords
import com.shlok.ezer.core.engine.frontdesk.ReplyContext
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.diag.EzerLog
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

class DeskTurns(
    private val store: ConversationStore,
    
    private val executor: (conversationId: String, words: DeskWords) -> DeskToolExecutor,
    
    private val title: suspend (conversationId: String, first: String) -> Unit,
    private val scope: CoroutineScope,
    private val io: CoroutineContext,
) {
    private val lines = HashMap<String, DeskLine>()

    init {
        scope.launch {
            store.deletions.collect { id ->
                val line = synchronized(lines) { lines[id] }
                if (line != null && line.epoch != store.epoch(id)) synchronized(lines) { if (lines[id] === line) lines.remove(id) }
            }
        }
    }

    
    fun line(conversationId: String): DeskLine {
        val epoch = store.epoch(conversationId)
        return synchronized(lines) {
            lines[conversationId]?.takeIf { it.epoch == epoch }
                ?: DeskLine(conversationId, epoch, store, executor, title, scope, io).also { lines[conversationId] = it }
        }
    }
}

interface DeskTurnSink {
    
    suspend fun said(now: String) {}

    
    fun dispatched(taskId: String) {}

    
    fun handled(tool: String, taskId: String?) {}

    
    fun finished(spoken: String, failure: String?, stopped: Boolean) {}

    /** The turn is shown, and will be gone after a restart. */
    fun unsaved() {}
}

data class DeskTurnOutcome(val spoken: String, val failure: String?, val tasks: List<String>)

class DeskLine internal constructor(
    val conversationId: String,
    
    val epoch: Long,
    private val store: ConversationStore,
    private val executorOf: (String, DeskWords) -> DeskToolExecutor,
    private val title: suspend (String, String) -> Unit,
    private val scope: CoroutineScope,
    private val io: CoroutineContext,
) {
    
    val queue = Mutex()

    private var executor: DeskToolExecutor? = null

    
    private var reportExecutor: DeskToolExecutor? = null

    
    private val said = CopyOnWriteArrayList<String>()

    
    @Volatile private var current: String? = null

    
    @Volatile private var named = false

    
    val words = object : DeskWords {
        override fun said(fragment: String): String? {
            current?.takeIf { DeskWords.matches(it, fragment) }?.let { return it }
            return said.lastOrNull { DeskWords.matches(it, fragment) }
        }

        override fun saidNow(fragment: String): String? = current?.takeIf { DeskWords.matches(it, fragment) }
    }

    
    fun remember(text: String): String =
        UserWords.saidToDesk(text).also { if (it.isNotBlank()) said += it }

    
    fun name(first: String) {
        if (named) return
        named = true
        scope.launch(io) {
            try {
                title(conversationId, first)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    
    suspend fun reply(brain: DeskBrain, text: String, runId: String, startedAt: Long, sink: DeskTurnSink, via: String? = null): DeskTurnOutcome {
        val reply = StringBuilder()
        val tasks = mutableListOf<String>()
        var failure: String? = null
        try {
            prepare(brain, runId)
            current = UserWords.saidToDesk(text).ifBlank { null }
            withContext(store.meter(conversationId)) {
                brain.reply(text, context(reply, tasks, executor(words), sink))
            }
        } catch (e: CancellationException) {
            current = null
            val spoken = reply.toString()
            sink.finished(spoken, null, stopped = true)
            withContext(NonCancellable) {
                if (!persist(Turn(text, spoken, DeskTurn.STATUS, runId = runId, atMs = startedAt, deskTasks = tasks, via = via))) sink.unsaved()
            }
            throw e
        } catch (e: Exception) {
            failure = (e as? ModelError)?.let { FailureTexts.text(FailureCode.of(it)) } ?: e.message ?: e::class.simpleName ?: "error"
            // The work runs and shows how it goes. That the model could not add another word to it is no failure of the turn.
            if (tasks.isNotEmpty()) {
                EzerLog.w("EzerChat", "the work was started, but the reply about it broke off: $failure")
                failure = null
            }
        }
        current = null
        val spoken = reply.toString()
        sink.finished(spoken, failure, stopped = false)
        if (!persist(Turn(text, spoken, DeskTurn.STATUS, note = failure, runId = runId, atMs = startedAt, deskTasks = tasks, via = via))) sink.unsaved()
        return DeskTurnOutcome(spoken, failure, tasks.toList())
    }

    
    suspend fun notice(brain: DeskBrain, notice: String, taskId: String, reply: StringBuilder, tasks: MutableList<String>, sink: DeskTurnSink) {
        if (taskId !in tasks) tasks.add(0, taskId)
        prepare(brain)
        withContext(store.meter(conversationId)) {
            brain.notice(notice, context(reply, tasks, executor(DeskWords.None), sink))
        }
    }

    
    suspend fun dispatchFiles(typed: String, title: String, attach: suspend (child: String) -> String?): Pair<List<String>, String?> {
        val result = try {
            executor(words).dispatchWithFiles(typed, title, attach)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        val status = result?.string("status")
        val taskId = result?.string("task_id")?.takeIf { status == "started" || status == "queued" }
        val failure = if (taskId == null) result?.string("reason") ?: status ?: "dispatch_error" else null
        return listOfNotNull(taskId) to failure
    }

    
    suspend fun taskOutput(taskId: String): TaskOutput = withContext(io) { DeskReports.taskOutput(store, taskId) }

    
    /** Saves the question before it is answered, in the order asked. [persist] with the same run puts the answer to it. */
    suspend fun open(turn: Turn): Boolean = opening.withLock { persist(turn) }

    private val opening = Mutex()

    
    /** False when the phone could not write it. A chat that was deleted meanwhile is left alone, and that is no failure. */
    suspend fun persist(turn: Turn, files: List<SharedFile> = emptyList()): Boolean {
        return withContext(io) {
            try {
                val saved = store.put(conversationId, turn, files, runEpoch = epoch)
                if (!saved && turn.via != null) throw java.io.IOException("Conversation was deleted before the reply could be saved")
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (turn.via != null) throw e as? java.io.IOException ?: java.io.IOException("Could not save the external reply", e)
                EzerLog.e("EzerChat", "a message could not be saved", e)
                false
            }
        }
    }

    private fun context(reply: StringBuilder, tasks: MutableList<String>, exec: DeskToolExecutor, sink: DeskTurnSink) = object : ReplyContext {
        
        private var fresh = false

        override suspend fun nextRound() {
            fresh = reply.isNotEmpty()
        }

        override suspend fun say(delta: String) {
            if (fresh && delta.isNotBlank()) {
                reply.setLength(0)
                fresh = false
            }
            if (fresh) return
            reply.append(delta)
            EndlessText.before(reply.toString())?.let { reply.setLength(0); reply.append(it) }
            sink.said(reply.toString())
        }

        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject {
            val result = exec.execute(name, arguments)
            val status = result.string("status")
            val taskId = result.string("task_id")
            if (name == DeskTools.DISPATCH && taskId != null && (status == "started" || status == "queued")) {
                tasks += taskId
                sink.dispatched(taskId)
            } else if (name != DeskTools.DISPATCH && status == "ok") {
                sink.handled(name, arguments.string("task_id"))
            }
            return result
        }
    }

    
    private suspend fun prepare(brain: DeskBrain, asking: String? = null) {
        // The question being answered is saved already, and maybe the ones sent after it. The brain gets it as the question.
        val prior = withContext(io) { runCatching { store.turns(conversationId) }.getOrDefault(emptyList()) }
            .takeWhile { asking == null || it.runId != asking }
        said.addAllAbsent(prior.map { UserWords.saidToDesk(it.userText) }.filter { it.isNotBlank() })
        brain.seed(prior)
    }

    
    private suspend fun executor(check: DeskWords): DeskToolExecutor {
        val report = check === DeskWords.None
        synchronized(this) { if (report) reportExecutor else executor }?.let { return it }
        val made = withContext(io) { executorOf(conversationId, check) }
        return synchronized(this) {
            if (report) reportExecutor ?: made.also { reportExecutor = it } else executor ?: made.also { executor = it }
        }
    }

    private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull
}
