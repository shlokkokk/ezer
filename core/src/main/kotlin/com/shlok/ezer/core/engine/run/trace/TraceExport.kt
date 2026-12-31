package com.shlok.ezer.core.engine.run.trace

import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest
import io.opentelemetry.proto.common.v1.AnyValue
import io.opentelemetry.proto.common.v1.ArrayValue
import io.opentelemetry.proto.common.v1.InstrumentationScope
import io.opentelemetry.proto.common.v1.KeyValue
import io.opentelemetry.proto.resource.v1.Resource
import io.opentelemetry.proto.trace.v1.ResourceSpans
import io.opentelemetry.proto.trace.v1.ScopeSpans
import io.opentelemetry.proto.trace.v1.Span
import kotlinx.serialization.SerializationException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** A trace for other programs. What is missing in it is said where it is missing, also for traces of older versions, which did not note it. */
internal class TraceExport(private val archive: TraceArchive) {
    private class Missing(val path: String, val reason: String, val atNanos: Long)

    fun spans(): List<Span> {
        val all = archive.allSpans()
        val task = all.first()
        val old = task.fact(Facts.VERSION) == null
        val partial = task.word(Facts.STATUS) == Facts.PARTIAL
        if (!old && !partial) return all
        val reasons = LinkedHashSet<String>()
        task.word(Facts.STOP_REASON)?.let(reasons::add)
        val work = all.drop(1).map { span ->
            val missing = if (span.fact(Facts.ATTEMPT) == null) emptyList() else missingIn(span, old)
            reasons += missing.map { it.reason }
            if (missing.isEmpty()) span else span.toBuilder().addAllEvents(missing.map(::event)).build()
        }
        if (partial) {
            if (task.startTimeUnixNano == task.endTimeUnixNano) reasons += "not_finalized"
            if (old && task.word(Facts.OUTCOME) == "cancelled") reasons += "run_cancelled"
            if (reasons.isEmpty()) reasons += "unknown"
        }
        return if (reasons.isEmpty()) all else listOf(withReasons(task, reasons)) + work
    }

    private fun missingIn(request: Span, old: Boolean): List<Missing> = buildList {
        val id = request.spanId.hex()
        val sentAt = request.startTimeUnixNano
        val manifest = archive.manifest(id)
        if (manifest.isFile) {
            val parts = try {
                archive.partsOf(manifest)
            } catch (e: SerializationException) {
                null
            } catch (e: IOException) {
                null
            }
            if (parts == null) add(Missing("request_manifest", "manifest_unreadable", sentAt))
            parts.orEmpty().filter { it.truncated }.forEach { add(Missing(it.path, it.reason ?: if (it.blob == null) Cut.RUN_SIZE else OLD_BLOCK_SIZE, sentAt)) }
        }
        (request.word(Facts.REPLY_CUT) ?: if (old) oldReplyCut(archive.reply(id)) else null)?.let { add(Missing("response", it, request.endTimeUnixNano)) }
    }

    /** Older versions only wrote a mark at the end of the text. */
    private fun oldReplyCut(reply: File): String? {
        if (!reply.isFile) return null
        val end = RandomAccessFile(reply, "r").use { file ->
            ByteArray(minOf(file.length(), Cut.MARK.length + 1L).toInt()).also {
                file.seek(file.length() - it.size)
                file.readFully(it)
            }.decodeToString()
        }
        return when (end) {
            "\n${Cut.MARK}" -> OLD_BLOCK_SIZE
            Cut.MARK -> Cut.RUN_SIZE
            else -> null
        }
    }

    private fun event(missing: Missing) = Span.Event.newBuilder().setName("ezer.trace.truncated").setTimeUnixNano(missing.atNanos)
        .addAttributes(textFact("ezer.block.path", missing.path)).addAttributes(textFact("ezer.truncation.reason", missing.reason)).build()

    private fun withReasons(task: Span, reasons: Set<String>): Span {
        val list = AnyValue.newBuilder().setArrayValue(ArrayValue.newBuilder().addAllValues(reasons.map(::textValue)))
        val facts = task.attributesList.map { if (it.key == Facts.STATUS) textFact(Facts.STATUS, Facts.PARTIAL) else it }
        return task.toBuilder().clearAttributes().addAllAttributes(facts).addAttributes(KeyValue.newBuilder().setKey(Facts.PARTIAL_REASONS).setValue(list)).build()
    }

    companion object {
        private const val OLD_BLOCK_SIZE = "block_limit"

        private fun Span.word(key: String): String? = fact(key)?.stringValue

        fun packet(spans: List<Span>): ByteArray {
            val scope = ScopeSpans.newBuilder().setScope(InstrumentationScope.newBuilder().setName("ezer.harness")).addAllSpans(spans)
            val app = Resource.newBuilder().addAttributes(textFact("service.name", "Ezer"))
            return ExportTraceServiceRequest.newBuilder().addResourceSpans(ResourceSpans.newBuilder().setResource(app).addScopeSpans(scope)).build().toByteArray()
        }
    }
}
