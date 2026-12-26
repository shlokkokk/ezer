package com.shlok.ezer.core.engine.run.trace

import com.shlok.ezer.core.engine.run.record.RunEvent
import com.shlok.ezer.core.engine.run.record.RunSink
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.InferenceProtocol
import com.shlok.ezer.core.model.InferenceRequest
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.ReportedTokens
import com.shlok.ezer.core.tool.Verb
import io.opentelemetry.proto.trace.v1.Span
import kotlinx.serialization.json.JsonObject
import java.io.File
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

class TraceStore(
    private val directory: File,
    private val byteLimit: Int = 8 * 1024 * 1024,
    storageLimitBytes: Long = DEFAULT_LIMIT_MIB * MIB,
) {
    private val disk = TraceDisk(directory, storageLimitBytes)
    private val active = HashMap<String, RunTrace>()

    fun setStorageLimit(bytes: Long) {
        disk.setLimit(bytes)
    }

    @Synchronized
    fun start(id: String): RunTrace? {
        if (!TraceDisk.RUN_ID.matches(id) || id in active) return null
        val dir = File(directory, id)
        if (!disk.open(dir)) return null
        val archive = TraceArchive(dir, disk)
        archive.initialize()
        val trace = RunTrace(archive, byteLimit)
        active[id] = trace
        return trace
    }

    @Synchronized
    fun finish(trace: RunTrace) {
        val id = trace.archive.runId
        active.remove(id)
        disk.close(trace.archive.dir)
    }

    @Synchronized
    fun stopAll() {
        val snapshot = active.values.toList()
        active.clear()
        for (trace in snapshot) {
            disk.close(trace.archive.dir)
        }
    }

    @Synchronized
    fun recording(id: String): Boolean = id in active

    fun archive(id: String): TraceArchive? {
        if (!TraceDisk.RUN_ID.matches(id)) return null
        val dir = File(directory, id)
        return if (dir.isDirectory) TraceArchive(dir, disk) else null
    }

    companion object {
        const val DEFAULT_LIMIT_MIB: Int = 100
        const val MIB: Long = 1024L * 1024L
    }
}

class RunTrace(
    internal val archive: TraceArchive,
    private val byteLimit: Int,
) : RunSink {
    private class SpanLimitReached : Exception()

    private val traceId = LocalSpan.newTraceId()
    private val rootSpan = LocalSpan(traceId, "run", kind = Span.SpanKind.SPAN_KIND_SERVER)
        .setAttribute(LocalSpan.ATTR_RUN_ID, archive.runId)
    private var bytesUsed = 0L
    private var failed = false

    @Synchronized
    internal fun begin(
        call: TraceCall,
        payload: JsonObject,
        messages: List<Message>,
        attempt: Long,
        provider: String,
        protocol: InferenceProtocol,
    ): LocalSpan {
        val span = LocalSpan(
            traceId = traceId,
            name = "model_call",
            parent = rootSpan,
            kind = Span.SpanKind.SPAN_KIND_CLIENT,
            step = call.step.toLong(),
        )
            .setAttribute(LocalSpan.ATTR_RUN_ID, archive.runId)
            .setAttribute(LocalSpan.ATTR_ATTEMPT, attempt)
            .setAttribute(LocalSpan.ATTR_PROVIDER, provider)
            .setAttribute(LocalSpan.ATTR_PROTOCOL, protocol.name)
            .setAttribute(LocalSpan.ATTR_SPAN_TYPE, "llm")

        if (!failed && bytesUsed < byteLimit) {
            try {
                val blocks = TracePayload.blocks(payload, messages, call.verb, protocol)
                val parts = blocks.map { block ->
                    val bytes = block.text.toByteArray(Charsets.UTF_8)
                    val written = archive.putBlock(block.digest, bytes, block.path)
                    bytesUsed += written
                    BodyPart(block.path, block.digest, truncated = block.truncation != null, reason = block.truncation)
                }
                bytesUsed += archive.writeBody(span.id, parts)
                span.setAttribute(LocalSpan.ATTR_CAPTURED, true)
            } catch (_: TraceDiskFull) {
                failed = true
                span.setAttribute(LocalSpan.ATTR_CAPTURED, false)
            }
        }
        return span
    }

    @Synchronized
    internal fun httpStatus(span: LocalSpan, status: Int) {
        span.setAttribute(LocalSpan.ATTR_HTTP_STATUS, status.toLong())
    }

    @Synchronized
    internal fun end(
        span: LocalSpan,
        finishReason: String?,
        inputTokens: Int?,
        outputTokens: Int?,
        cachedTokens: Int?,
        reply: (() -> CapturedReply)? = null,
    ) {
        if (finishReason != null) span.setAttribute(LocalSpan.ATTR_FINISH_REASON, finishReason)
        if (inputTokens != null) span.setAttribute(LocalSpan.ATTR_INPUT_TOKENS, inputTokens.toLong())
        if (outputTokens != null) span.setAttribute(LocalSpan.ATTR_OUTPUT_TOKENS, outputTokens.toLong())
        if (cachedTokens != null) span.setAttribute(LocalSpan.ATTR_CACHED_TOKENS, cachedTokens.toLong())

        if (!failed && reply != null) {
            try {
                val captured = reply()
                val bytes = captured.text.toByteArray(Charsets.UTF_8)
                archive.writeReply(span.id, bytes)
                bytesUsed += bytes.size
                if (captured.truncation != null) {
                    span.setAttribute(LocalSpan.ATTR_TRUNCATED, captured.truncation)
                }
            } catch (_: TraceDiskFull) {
                failed = true
            }
        }
        runCatching { archive.store(span.snapshot()) }
    }

    @Synchronized
    internal fun toolStarted(step: Int, tool: String, callId: String, atMs: Long) {
        val span = LocalSpan(
            traceId = traceId,
            name = tool,
            parent = rootSpan,
            kind = Span.SpanKind.SPAN_KIND_INTERNAL,
            step = step.toLong(),
            startTimeUnixNano = atMs * 1_000_000L,
        )
            .setAttribute(LocalSpan.ATTR_TOOL_NAME, tool)
            .setAttribute(LocalSpan.ATTR_TOOL_CALL_ID, callId)
            .setAttribute(LocalSpan.ATTR_SPAN_TYPE, "tool")
        runCatching { archive.store(span.snapshot(atMs * 1_000_000L)) }
    }

    @Synchronized
    override fun event(event: RunEvent) {
        when (event) {
            is RunEvent.TaskStarted -> {
                rootSpan.setAttribute(LocalSpan.ATTR_GOAL, event.goal)
                rootSpan.setAttribute(LocalSpan.ATTR_REQUEST_MODEL, event.model)
                runCatching { archive.store(rootSpan.snapshot(event.atMs * 1_000_000L)) }
            }
            is RunEvent.TaskEnded -> {
                finish(event.outcome, event.atMs, event.kind)
            }
            else -> Unit
        }
    }

    @Synchronized
    internal fun finish(outcome: String, atMs: Long? = null, kind: String? = null) {
        rootSpan.setAttribute(LocalSpan.ATTR_OUTCOME, outcome)
        if (kind != null) rootSpan.setAttribute(LocalSpan.ATTR_ERROR, kind)
        val endNs = (atMs ?: System.currentTimeMillis()) * 1_000_000L
        runCatching { archive.store(rootSpan.snapshot(endNs)) }
    }

    override fun media(id: Int, bytes: ByteArray) {}
}

class TraceCall(
    val run: RunTrace,
    val step: Int,
    val model: ChatModel,
    val verb: (String) -> Verb? = { null },
    private val contextChange: String? = null,
    private val messages: List<Message> = emptyList(),
) : AbstractCoroutineContextElement(Key) {
    private var attemptCount = 0L
    private var changeReported = false

    fun takeChange(): String? {
        if (changeReported) return null
        changeReported = true
        return contextChange
    }

    internal inner class Attempt(
        val span: LocalSpan,
        private val protocol: InferenceProtocol,
    ) {
        fun httpStatus(status: Int) {
            run.httpStatus(span, status)
        }

        fun usage(obj: JsonObject): ReportedTokens? = protocol.usageIn(obj)
    }

    internal fun begin(
        payload: JsonObject,
        messages: List<Message> = this.messages,
        provider: String = "",
        protocol: InferenceProtocol = InferenceProtocol.Chat,
    ): LocalSpan {
        attemptCount++
        return run.begin(this, payload, messages, attemptCount, provider, protocol)
    }

    internal fun sending(request: InferenceRequest): Attempt {
        val span = begin(request.payload, messages, request.provider, request.protocol)
        return Attempt(span, request.protocol)
    }

    fun finish(span: LocalSpan, finishReason: String?, reply: ModelReply) {
        run.end(
            span = span,
            finishReason = finishReason,
            inputTokens = reply.usage?.inputTokens,
            outputTokens = reply.usage?.outputTokens,
            cachedTokens = reply.usage?.cachedInputTokens,
            reply = { TracePayload.reply(reply, verb) },
        )
    }

    fun finishError(span: LocalSpan, body: String) {
        span.error()
        run.end(
            span = span,
            finishReason = "error",
            inputTokens = null,
            outputTokens = null,
            cachedTokens = null,
            reply = { TracePayload.errorBody(body) },
        )
    }

    companion object Key : CoroutineContext.Key<TraceCall>
}
