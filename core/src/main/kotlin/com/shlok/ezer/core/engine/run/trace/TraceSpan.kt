package com.shlok.ezer.core.engine.run.trace

import com.google.protobuf.ByteString
import io.opentelemetry.proto.common.v1.AnyValue
import io.opentelemetry.proto.common.v1.KeyValue
import io.opentelemetry.proto.trace.v1.Span
import io.opentelemetry.proto.trace.v1.Span.SpanKind
import io.opentelemetry.proto.trace.v1.Status
import okio.ByteString.Companion.toByteString
import java.security.SecureRandom

/** One piece of work in a trace, in the OpenTelemetry format. Until it is over it ends when it began. */
internal class TraceSpan private constructor(private val under: TraceSpan?, name: String, kind: SpanKind, private val startNanos: Long, val step: Long?) {
    private val traceId: ByteString = under?.traceId ?: freshId(TRACE_ID_BYTES)
    private val spanId: ByteString = freshId(SPAN_ID_BYTES)
    val id: String = spanId.hex()
    private val facts = LinkedHashMap<String, AnyValue>()
    private var failed = false
    private val fixed = Span.newBuilder().setTraceId(traceId).setSpanId(spanId).setFlags(SAMPLED).setName(name).setKind(kind).setStartTimeUnixNano(startNanos)
        .apply { under?.let { parentSpanId = it.spanId } }.buildPartial()

    operator fun set(key: String, value: String) { facts[key] = textValue(value) }
    operator fun set(key: String, value: Long) { facts[key] = AnyValue.newBuilder().setIntValue(value).build() }
    operator fun set(key: String, value: Boolean) { facts[key] = AnyValue.newBuilder().setBoolValue(value).build() }

    fun fail() { failed = true }

    fun below(name: String, kind: SpanKind, startNanos: Long, step: Long) = TraceSpan(this, name, kind, startNanos, step)

    fun written(endNanos: Long = startNanos): Span = fixed.toBuilder().setEndTimeUnixNano(maxOf(startNanos, endNanos)).run {
        for ((key, value) in facts) addAttributes(KeyValue.newBuilder().setKey(key).setValue(value))
        if (failed) status = Status.newBuilder().setCode(Status.StatusCode.STATUS_CODE_ERROR).build()
        build()
    }

    companion object {
        private const val TRACE_ID_BYTES = 16
        private const val SPAN_ID_BYTES = 8
        private const val SAMPLED = 1
        private val random = SecureRandom()

        fun root(name: String, startNanos: Long) = TraceSpan(null, name, SpanKind.SPAN_KIND_INTERNAL, startNanos, null)

        /** An id of zeros only is not allowed. */
        private fun freshId(size: Int): ByteString = generateSequence { ByteArray(size).also(random::nextBytes) }.first { bytes -> bytes.any { it != 0.toByte() } }.let(ByteString::copyFrom)
    }
}

internal fun ByteString.hex(): String = toByteArray().toByteString().hex()
internal fun textValue(text: String): AnyValue = AnyValue.newBuilder().setStringValue(text).build()
internal fun textFact(key: String, text: String): KeyValue = KeyValue.newBuilder().setKey(key).setValue(textValue(text)).build()
internal fun Span.fact(key: String): AnyValue? = attributesList.firstOrNull { it.key == key }?.value
