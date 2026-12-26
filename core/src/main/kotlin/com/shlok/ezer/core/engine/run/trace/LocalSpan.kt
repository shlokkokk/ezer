package com.shlok.ezer.core.engine.run.trace

import com.google.protobuf.ByteString
import io.opentelemetry.proto.common.v1.AnyValue
import io.opentelemetry.proto.common.v1.KeyValue
import io.opentelemetry.proto.trace.v1.Span
import io.opentelemetry.proto.trace.v1.Status
import java.security.SecureRandom

class LocalSpan(
    val traceId: ByteString,
    val name: String,
    private val parent: LocalSpan? = null,
    private val kind: Span.SpanKind = Span.SpanKind.SPAN_KIND_INTERNAL,
    val step: Long? = null,
    private val startTimeUnixNano: Long = System.currentTimeMillis() * 1_000_000L,
) {
    private val spanIdBytes = ByteArray(8).also { random.nextBytes(it) }
    val id: String = spanIdBytes.joinToString("") { "%02x".format(it) }

    private val attributes = LinkedHashMap<String, AnyValue>()
    private var isError = false

    fun setAttribute(key: String, value: String): LocalSpan {
        attributes[key] = AnyValue.newBuilder().setStringValue(value).build()
        return this
    }

    fun setAttribute(key: String, value: Long): LocalSpan {
        attributes[key] = AnyValue.newBuilder().setIntValue(value).build()
        return this
    }

    fun setAttribute(key: String, value: Boolean): LocalSpan {
        attributes[key] = AnyValue.newBuilder().setBoolValue(value).build()
        return this
    }

    fun error() {
        isError = true
    }

    fun snapshot(endTimeUnixNano: Long = System.currentTimeMillis() * 1_000_000L): Span {
        val builder = Span.newBuilder()
            .setTraceId(traceId)
            .setSpanId(ByteString.copyFrom(spanIdBytes))
            .setName(name)
            .setKind(kind)
            .setStartTimeUnixNano(startTimeUnixNano)
            .setEndTimeUnixNano(maxOf(startTimeUnixNano, endTimeUnixNano))

        if (parent != null) {
            builder.parentSpanId = ByteString.copyFrom(parent.spanIdBytes)
        }
        if (step != null && ATTR_STEP !in attributes) {
            builder.addAttributes(
                KeyValue.newBuilder()
                    .setKey(ATTR_STEP)
                    .setValue(AnyValue.newBuilder().setIntValue(step))
                    .build(),
            )
        }
        for ((k, v) in attributes) {
            builder.addAttributes(KeyValue.newBuilder().setKey(k).setValue(v).build())
        }
        if (isError) {
            builder.status = Status.newBuilder().setCode(Status.StatusCode.STATUS_CODE_ERROR).build()
        } else {
            builder.status = Status.newBuilder().setCode(Status.StatusCode.STATUS_CODE_OK).build()
        }
        return builder.build()
    }

    companion object {
        internal val random: SecureRandom = SecureRandom()

        const val ATTR_RUN_ID = "ezer.run.id"
        const val ATTR_STEP = "ezer.step"
        const val ATTR_ATTEMPT = "ezer.attempt"
        const val ATTR_OUTCOME = "ezer.outcome"
        const val ATTR_ERROR = "ezer.error"
        const val ATTR_TOOL_NAME = "gen_ai.tool.name"
        const val ATTR_TOOL_CALL_ID = "gen_ai.tool.call.id"
        const val ATTR_REQUEST_MODEL = "gen_ai.request.model"
        const val ATTR_SYSTEM = "gen_ai.system"
        const val ATTR_INPUT_TOKENS = "gen_ai.usage.input_tokens"
        const val ATTR_OUTPUT_TOKENS = "gen_ai.usage.output_tokens"
        const val ATTR_CACHED_TOKENS = "gen_ai.usage.cached_tokens"
        const val ATTR_HTTP_STATUS = "http.response.status_code"
        const val ATTR_PROTOCOL = "ezer.protocol"
        const val ATTR_CAPTURED = "ezer.captured"
        const val ATTR_TRUNCATED = "ezer.truncated"
        const val ATTR_CONTEXT_CHANGE = "ezer.context_change"
        const val ATTR_DIFFERENCE = "ezer.difference"
        const val ATTR_FINISH_REASON = "gen_ai.response.finish_reason"
        const val ATTR_GOAL = "ezer.goal"
        const val ATTR_SPAN_TYPE = "ezer.span.type"
        const val ATTR_DURATION_MS = "ezer.duration_ms"
        const val ATTR_PROVIDER = "ezer.provider"

        fun newTraceId(): ByteString = ByteString.copyFrom(ByteArray(16).also { random.nextBytes(it) })
    }
}
