package com.shlok.ezer.core.engine.run.trace

import io.opentelemetry.proto.trace.v1.Span
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** One line in the list of a trace. The texts are only read when somebody asks for them. */
data class TraceRow(
    val id: String, val name: String, val step: Long?, val attempt: Long?, val status: String,
    val input: Long?, val cached: Long?, val output: Long?, val durationMs: Long,
    val difference: String?, val contextChange: String?, val captured: Boolean, val toolCallId: String?,
) {
    val uncached: Long? get() = if (input == null || cached == null) null else input - cached
}

/** A part of a request. [blob] names the file with its text, null when the text was not kept. */
@Serializable
internal data class BodyPart(val path: String, val blob: String?, val truncated: Boolean, val reason: String? = null)

/**
 * The files of one trace: `root.pb` for the task, `spans` for requests and tools, `requests` for what was sent and answered, and `blocks`
 * with the texts. A text that is sent again and again, such as the rules, is kept once.
 */
class TraceArchive internal constructor(internal val dir: File, private val disk: TraceDisk) {
    val runId: String get() = dir.name
    internal val root = TraceDisk.rootOf(dir)
    private val spans = File(dir, "spans")
    private val requests = File(dir, "requests")
    private val blocks = File(dir, "blocks")

    internal fun prepare() {
        if (listOf(spans, requests, blocks).any { !it.mkdir() }) throw IOException("trace directory")
    }

    internal fun save(span: Span) = disk.write(dir, if (span.parentSpanId.isEmpty) root else File(spans, span.spanId.hex() + ".pb"), span.toByteArray(), "span")

    internal fun hasBlock(key: String): Boolean = File(blocks, key).isFile

    /** Gives the number of bytes that were added. */
    internal fun saveBlock(key: String, text: ByteArray, path: String): Int {
        if (hasBlock(key)) return 0
        disk.write(dir, File(blocks, key), text, path)
        return text.size
    }

    internal fun saveRequest(id: String, parts: List<BodyPart>): Int {
        val text = Json.encodeToString(PARTS, parts).toByteArray()
        disk.write(dir, manifest(id), text, "request_manifest")
        return text.size
    }

    internal fun saveReply(id: String, text: ByteArray) = disk.write(dir, reply(id), text, "response")

    internal fun manifest(id: String) = File(requests, "$id.json")
    internal fun reply(id: String) = File(requests, "$id.reply")
    internal fun partsOf(manifest: File): List<BodyPart> = Json.decodeFromString(PARTS, manifest.readText())

    /** The task first, then everything in the order in which it began. */
    internal fun allSpans(): List<Span> = listOf(Span.parseFrom(root.readBytes())) +
        spans.listFiles().orEmpty().filter { it.extension == "pb" }.map { Span.parseFrom(it.readBytes()) }.sortedBy { it.fact(Facts.SEQUENCE)?.intValue }

    fun rows(): List<TraceRow> = allSpans().map { span ->
        fun number(key: String) = span.fact(key)?.intValue
        fun text(key: String) = span.fact(key)?.stringValue
        TraceRow(
            id = span.spanId.hex(), name = span.name, step = number(Facts.STEP), attempt = number(Facts.ATTEMPT), status = text(Facts.STATUS) ?: Facts.PARTIAL,
            input = number(Facts.INPUT), cached = number(Facts.CACHED), output = number(Facts.OUTPUT),
            durationMs = TimeUnit.NANOSECONDS.toMillis(span.endTimeUnixNano - span.startTimeUnixNano),
            difference = text(Facts.FIRST_CHANGE), contextChange = text(Facts.CHANGE), captured = span.fact(Facts.CAPTURED)?.boolValue == true, toolCallId = text(Facts.CALL_ID),
        )
    }

    /** Request and reply as one text, piece by piece. Null when nothing was kept for [id]. */
    private fun texts(id: String): Sequence<String>? {
        val manifest = manifest(id)
        if (!SPAN_ID.matches(id) || !manifest.isFile) return null
        return sequence {
            for (part in partsOf(manifest)) {
                yield("${part.path}\n")
                if (part.blob != null) {
                    require(BLOCK_KEY.matches(part.blob)) { "not a block" }
                    yield(File(blocks, part.blob).readText())
                }
                yield(if (part.truncated) "\n[truncated]\n\n" else "\n\n")
            }
            val reply = reply(id)
            if (reply.isFile) {
                yield("response\n")
                yield(reply.readText())
            }
        }
    }

    data class Page(val text: String, val hasMore: Boolean)

    /** Up to [limit] letters from [offset] on. Only one part of the request is in memory at a time. */
    fun bodyPage(id: String, offset: Int = 0, limit: Int = 3000): Page? {
        require(offset >= 0 && limit in 1..MOST_ON_A_PAGE) { "no such page" }
        val texts = texts(id) ?: return null
        val page = StringBuilder()
        var before = offset
        for (text in texts) {
            val from = minOf(before, text.length)
            before -= from
            if (from == text.length) continue
            val to = minOf(text.length, from + limit - page.length)
            page.append(text, from, to)
            if (to < text.length) return Page(page.toString(), hasMore = true)
        }
        return Page(page.toString(), hasMore = false)
    }

    /** For other programs. Only with [includeBody], which gives a ZIP file, the texts of the requests go along. */
    fun save(output: OutputStream, includeBody: Boolean): Unit = disk.reading(dir) {
        val spans = TraceExport(this).spans()
        val packet = TraceExport.packet(spans)
        if (includeBody) ZipOutputStream(output).use { zip ->
            zip.entry("trace.pb") { write(packet) }
            for (id in spans.map { it.spanId.hex() }) texts(id)?.let { texts -> zip.entry("requests/$id.txt") { texts.forEach { write(it.toByteArray()) } } }
        } else {
            output.write(packet)
        }
    }

    private inline fun ZipOutputStream.entry(name: String, fill: ZipOutputStream.() -> Unit) {
        putNextEntry(ZipEntry(name))
        fill()
        closeEntry()
    }

    private companion object {
        const val MOST_ON_A_PAGE = 65_536
        val SPAN_ID = Regex("[0-9a-f]{16}")
        val BLOCK_KEY = Regex("[0-9a-f]{64}")
        val PARTS = ListSerializer(BodyPart.serializer())
    }
}

/** Names inside the files. They never change: old traces are read with them. */
internal object Facts {
    const val STEP = "ezer.step.index"
    const val SEQUENCE = "ezer.sequence"
    const val ATTEMPT = "ezer.attempt"
    const val STATUS = "ezer.status"
    const val PARTIAL = "partial"
    const val OUTCOME = "ezer.run.outcome"
    const val CAPTURED = "ezer.request.captured"
    const val CHANGE = "ezer.context.change"
    const val FIRST_CHANGE = "ezer.context.first_changed_block"
    const val TOOL_MS = "ezer.tool.duration_ms"
    const val VERSION = "ezer.trace.format_version"
    const val STOP_REASON = "ezer.trace.stop_reason"
    const val STOPPED_STEP = "ezer.trace.stopped_step"
    const val STOPPED_BLOCK = "ezer.trace.stopped_block"
    const val REPLY_CUT = "ezer.trace.reply_truncation"
    const val PARTIAL_REASONS = "ezer.trace.partial_reasons"
    const val OPERATION = "gen_ai.operation.name"
    const val MODEL = "gen_ai.request.model"
    const val PROVIDER = "gen_ai.provider.name"
    const val INPUT = "gen_ai.usage.input_tokens"
    const val CACHED = "gen_ai.usage.cache_read.input_tokens"
    const val OUTPUT = "gen_ai.usage.output_tokens"
    const val TOOL = "gen_ai.tool.name"
    const val CALL_ID = "gen_ai.tool.call.id"
    const val HTTP_STATUS = "http.response.status_code"
}

/** Why something is missing. These words stand in the files too. */
internal object Cut {
    const val BLOCK_SIZE = "block_size_limit"
    const val NESTING = "nesting_limit"
    const val RUN_SIZE = "run_body_limit"
    const val MARK = "[truncated]"
}
