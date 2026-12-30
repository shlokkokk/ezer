package com.shlok.ezer.core.engine.run.trace

import com.shlok.ezer.core.engine.net.jsonObjectOrNull
import com.shlok.ezer.core.engine.model.RequestWatch
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelProtocol
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.tool.Verb
import io.opentelemetry.proto.trace.v1.Span.SpanKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import okio.ByteString.Companion.toByteString
import java.io.IOException
import java.util.IdentityHashMap
import java.util.concurrent.TimeUnit.MILLISECONDS

/**
 * Records one task for people who want to see exactly what was sent and what came back. Recording only ever stops itself: whatever goes
 * wrong in here, the task goes on. Once stopped, nothing that comes late opens it again.
 */
class RunTrace internal constructor(internal val archive: TraceArchive, private val byteLimit: Int) : RunSink {
    private val startedAt = MILLISECONDS.toNanos(System.currentTimeMillis())
    private val ticksAtStart = System.nanoTime()
    private val task = TraceSpan.root("invoke_agent Ezer", now())
    @Volatile private var recording = true
    private val open = LinkedHashSet<TraceSpan>()
    private val tools = HashMap<Pair<Int, String>, TraceSpan>()
    private val attempts = HashMap<Int, Long>()

    /** What each model was sent last, as paths and prints. */
    private val lastSent = IdentityHashMap<ChatModel, List<Pair<String, String>>>()
    private var spans = 0L
    private var textBytes = 0
    private var somethingCut = false
    private var toolsOpened = false
    private var outcome: String? = null
    private var firstFailure: Failure? = null

    private class Failure(val error: Exception, val step: Long?)
    private class TooManySpans : Exception()

    init {
        task[Facts.OPERATION] = "invoke_agent"
        task[Facts.STATUS] = Facts.PARTIAL
        task[Facts.VERSION] = FORMAT
        archive.save(task.written())
    }

    /** The clock of the phone may be set while the task runs. This one only goes on. */
    private fun now() = startedAt + System.nanoTime() - ticksAtStart

    /** Runs [call] and records every request it makes. [change] says what was done to the talk before. */
    internal suspend fun modelCall(step: Int, model: ChatModel, verb: (String?) -> Verb?, change: String?, messages: List<Message>, call: suspend () -> ModelReply): ModelReply {
        if (!recording) return call()
        val requests = Requests(step.toLong(), model, TraceText(verb), messages, change, currentCoroutineContext()[RequestWatch])
        var status = "error"
        var reply: ModelReply? = null
        try {
            return withContext(requests) { call() }.also {
                reply = it
                status = "ok"
            }
        } catch (e: CancellationException) {
            status = "cancelled"
            throw e
        } finally {
            requests.end(status, reply)
        }
    }

    /** Sees the requests of one call of a model. A service that refuses gets another one, so there may be several. */
    internal inner class Requests(
        private val step: Long, private val model: ChatModel, private val text: TraceText, private val messages: List<Message>, private var change: String?, private val outer: RequestWatch?,
    ) : RequestWatch() {
        private inner class Request(val span: TraceSpan, protocol: ModelProtocol) {
            val tokens = TokenReports(protocol)
            var refusal: String? = null
        }

        @Volatile private var current: Request? = null

        override fun sending(attempt: Int, protocol: ModelProtocol, host: String, body: JsonObject) {
            outer?.sending(attempt, protocol, host, body)
            end("error", null)
            current = begin(protocol, host, body)?.let { Request(it, protocol) }
        }

        override fun answered(status: Int) {
            outer?.answered(status)
            current?.let { httpStatus(it.span, status) }
        }

        override fun received(data: String) {
            outer?.received(data)
            current?.tokens?.read(data)
        }

        override fun refused(text: String) {
            outer?.refused(text)
            current?.refusal = text
        }

        override fun moved() { outer?.moved() }

        fun begin(protocol: ModelProtocol, host: String, body: JsonObject): TraceSpan? {
            if (!recording) return null
            // Reading pictures and hiding secrets takes a while, so it is done before anybody has to wait.
            val blocks = guarded(step, "request") { text.blocks(body, messages, protocol) } ?: return null
            return request(step, model, provider(protocol, host), blocks, change).also { change = null }
        }

        fun end(status: String, reply: ModelReply?) {
            val request = current ?: return
            current = null
            val refusal = request.refusal?.takeIf(String::isNotBlank)
            ended(request.span, status, request.tokens, when {
                reply != null -> { { text.reply(reply) } }
                refusal != null -> { { text.error(refusal) } }
                else -> null
            })
        }
    }

    private fun provider(protocol: ModelProtocol, host: String): String = when (protocol) {
        ModelProtocol.Messages -> "anthropic"
        ModelProtocol.GenerateContent -> "gcp.gemini"
        ModelProtocol.ChatCompletions, ModelProtocol.Responses -> if (OPENAI.any { host == it || host.endsWith(".$it") }) "openai" else "openai_compatible"
    }

    @Synchronized private fun request(step: Long, model: ChatModel, provider: String, blocks: List<RequestBlock>, change: String?): TraceSpan? = guarded(step) {
        val name = TraceText.name(model.name)
        val span = begin("chat $name", SpanKind.SPAN_KIND_CLIENT, step, now())
        span[Facts.OPERATION] = "chat"
        span[Facts.MODEL] = name
        span[Facts.ATTEMPT] = attempts.merge(step.toInt(), 1L, Long::plus)!!
        span[Facts.CAPTURED] = true
        span[Facts.PROVIDER] = provider
        listOfNotNull("tools_opened".takeIf { toolsOpened }, change).joinToString(",").takeIf(String::isNotEmpty)?.let { span[Facts.CHANGE] = it }
        toolsOpened = false
        val sent = blocks.map { it.path to it.print }
        span[Facts.FIRST_CHANGE] = firstChange(lastSent.put(model, sent), sent)
        val missing = keep(span, blocks)
        archive.save(span.written())
        if (missing != null) stop(Cut.RUN_SIZE, step, missing)
        span.takeIf { missing == null }
    }

    /** Where a service can no longer use what it kept of the last request. */
    private fun firstChange(before: List<Pair<String, String>>?, now: List<Pair<String, String>>): String {
        if (before == null) return "first"
        val same = before.zip(now).takeWhile { (old, new) -> old == new }.size
        val old = before.getOrNull(same)
        val new = now.getOrNull(same)
        return when {
            old == null && new == null -> "same"
            old == null -> "append ${new!!.first}"
            new == null || (old.first != new.first && now.none { it.first == old.first }) -> "removed ${old.first}"
            else -> new.first
        }
    }

    /** Gives the path of the first block for which the task has no room left, or null. */
    private fun keep(span: TraceSpan, blocks: List<RequestBlock>): String? {
        val parts = ArrayList<BodyPart>(blocks.size)
        for (block in blocks) {
            val bytes = block.text.toByteArray()
            val key = bytes.toByteString().sha256().hex()
            val more = if (archive.hasBlock(key)) 0 else bytes.size
            if (textBytes + more + (parts.size + 1) * BYTES_PER_PART > byteLimit) {
                span[Facts.STATUS] = "truncated"
                parts += BodyPart(block.path, null, true, Cut.RUN_SIZE)
                textBytes += archive.saveRequest(span.id, parts)
                return block.path
            }
            textBytes += archive.saveBlock(key, bytes, block.path)
            parts += BodyPart(block.path, key, block.cut != null, block.cut)
            if (block.cut != null) somethingCut = true
        }
        textBytes += archive.saveRequest(span.id, parts)
        return null
    }

    @Synchronized private fun httpStatus(span: TraceSpan, status: Int) {
        if (span in open) span[Facts.HTTP_STATUS] = status.toLong()
    }

    @Synchronized private fun ended(span: TraceSpan, status: String, tokens: TokenReports, reply: (() -> KeptText)?) {
        if (span !in open) return
        guarded(span.step) {
            tokens.input?.let { span[Facts.INPUT] = it.toLong() }
            tokens.cached?.let { span[Facts.CACHED] = it.toLong() }
            tokens.output?.let { span[Facts.OUTPUT] = it.toLong() }
            reply?.invoke()?.let { keepReply(span, it) }
            close(span, status, now())
        }
    }

    private fun keepReply(span: TraceSpan, reply: KeptText) {
        val bytes = reply.text.toByteArray()
        val fits = textBytes + bytes.size <= byteLimit
        val cut = if (fits) reply.cut else Cut.RUN_SIZE
        if (cut != null) {
            somethingCut = true
            span[Facts.REPLY_CUT] = cut
        }
        val kept = if (fits) bytes else Cut.MARK.toByteArray()
        archive.saveReply(span.id, kept)
        textBytes += kept.size
    }

    @Synchronized internal fun toolStarted(step: Int, name: String, callId: String, start: Long) {
        guarded(step.toLong()) {
            val span = tool(step, name, callId, start)
            tools[step to callId] = span
            archive.save(span.written())
        }
    }

    private fun tool(step: Int, name: String, callId: String?, startMs: Long): TraceSpan {
        val known = TraceText.name(name)
        return begin("execute_tool $known", SpanKind.SPAN_KIND_INTERNAL, step.toLong(), MILLISECONDS.toNanos(startMs)).also {
            it[Facts.OPERATION] = "execute_tool"
            it[Facts.TOOL] = known
            if (callId != null) it[Facts.CALL_ID] = TraceText.name(callId)
        }
    }

    @Synchronized override fun event(e: RunEvent) {
        when (e) {
            is RunEvent.ToolResult -> if (e.source == "model") guarded(e.step.toLong()) {
                val span = e.callId?.let { tools.remove(e.step to it) } ?: tool(e.step, e.tool, e.callId, e.atMs - e.durationMs)
                span[Facts.TOOL_MS] = e.durationMs
                close(span, if (failed(e.resultJson)) "error" else "ok", MILLISECONDS.toNanos(e.atMs))
            }
            is RunEvent.State -> if (e.name == "tools_opened") toolsOpened = true
            is RunEvent.TaskEnded -> outcome = e.outcome
            else -> Unit
        }
    }

    /** A long result was cut in the record and is no JSON any more. */
    private fun failed(result: String): Boolean = Json.jsonObjectOrNull(result)?.let { (it["ok"] as? JsonPrimitive)?.booleanOrNull == false } ?: CUT_FAILURE.matchesAt(result, 0)

    private fun begin(name: String, kind: SpanKind, step: Long, startNanos: Long): TraceSpan {
        if (spans >= MOST_SPANS) throw TooManySpans()
        val span = task.below(name, kind, startNanos, step)
        span[Facts.STEP] = step
        span[Facts.SEQUENCE] = ++spans
        span[Facts.STATUS] = Facts.PARTIAL
        open += span
        return span
    }

    private fun close(span: TraceSpan, status: String, endNanos: Long) {
        span[Facts.STATUS] = status
        if (status == "error") span.fail()
        open -= span
        seal(span, endNanos)
    }

    /** A full disk is found out here most often. It ends the recording with the next thing that happens. */
    private fun seal(span: TraceSpan, endNanos: Long) {
        try {
            archive.save(span.written(endNanos))
        } catch (e: IOException) {
            if (firstFailure == null) firstFailure = Failure(e, span.step)
        }
    }

    /** Null when nothing is recorded any more or [work] could not be done. Then recording ends here. */
    private fun <T> guarded(step: Long?, block: String? = null, work: () -> T): T? {
        if (!recording) return null
        if (firstFailure != null) {
            finish()
            return null
        }
        return try {
            work()
        } catch (e: Exception) {
            stop(reasonOf(e), step, (e as? TraceDiskFull)?.block ?: block)
            null
        } catch (e: StackOverflowError) {
            stop(BROKEN, step, block)
            null
        }
    }

    private fun reasonOf(e: Exception): String = when (e) {
        is TooManySpans -> "span_limit"
        is TraceDiskFull -> "storage_limit"
        is IOException -> "write_error"
        else -> BROKEN
    }

    /** Ends the recording. Without a [reason] the task itself is over. */
    @Synchronized internal fun finish(reason: String? = null) = stop(reason, null, null)

    @Synchronized private fun stop(reason: String?, step: Long?, block: String?) {
        if (!recording) return
        recording = false
        val unfinished = open.toList()
        unfinished.forEach { seal(it, now()) }
        open.clear()
        tools.clear()
        lastSent.clear()
        val failure = firstFailure
        val ended = outcome
        val why = reason ?: when {
            failure != null -> reasonOf(failure.error)
            ended == "cancelled" -> "run_cancelled"
            unfinished.isNotEmpty() -> "unfinished_spans"
            ended == null -> "missing_run_outcome"
            else -> null
        }
        val status = if (why != null || somethingCut || ended == null) Facts.PARTIAL else ended
        why?.let { task[Facts.STOP_REASON] = it }
        (step ?: failure?.step)?.let { task[Facts.STOPPED_STEP] = it }
        (block ?: (failure?.error as? TraceDiskFull)?.block)?.let { task[Facts.STOPPED_BLOCK] = it }
        ended?.let { task[Facts.OUTCOME] = it }
        task[Facts.STATUS] = status
        if (status == "failed" || status == "error") task.fail()
        seal(task, now())
    }

    private companion object {
        const val FORMAT = 2L
        const val MOST_SPANS = 1_024L

        /** About what one part takes in the list of a request. */
        const val BYTES_PER_PART = 192
        const val BROKEN = "capture_error"
        val OPENAI = listOf("openai.com", "chatgpt.com")
        val CUT_FAILURE = Regex("""\{\s*"ok"\s*:\s*false\b""")
    }
}
