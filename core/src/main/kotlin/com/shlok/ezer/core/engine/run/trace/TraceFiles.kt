package com.shlok.ezer.core.engine.run.trace

import io.opentelemetry.proto.trace.v1.Span
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@Serializable
data class BodyPart(
    val path: String,
    val blob: String,
    val truncated: Boolean = false,
    val reason: String? = null,
)

data class TraceRow(
    val id: String,
    val name: String,
    val step: Long?,
    val attempt: Long?,
    val status: String,
    val input: Long?,
    val cached: Long?,
    val output: Long?,
    val durationMs: Long,
    val difference: String?,
    val contextChange: String?,
    val captured: Boolean,
    val toolCallId: String?,
) {
    val uncached: Long?
        get() = input?.let { (it - (cached ?: 0L)).coerceAtLeast(0L) }
}

class TraceArchive internal constructor(
    internal val dir: File,
    private val disk: TraceDisk,
) {
    val runId: String get() = dir.name
    val root: File get() = File(dir, "root.pb")
    private val spansDir: File get() = File(dir, "spans")
    private val bodyDir: File get() = File(dir, "requests")
    private val blobs: File get() = File(dir, "blocks")

    data class Page(
        val text: String,
        val hasMore: Boolean,
    )

    internal fun initialize() {
        spansDir.mkdirs()
        bodyDir.mkdirs()
        blobs.mkdirs()
    }

    internal fun store(message: Span) {
        val bytes = message.toByteArray()
        val idHex = message.spanId.toByteArray().joinToString("") { "%02x".format(it) }
        val target = if (message.parentSpanId.isEmpty) root else File(spansDir, "$idHex.pb")
        disk.write(dir, target, bytes, label = target.name)
    }

    internal fun hasBlock(key: String): Boolean =
        BLOCK_ID.matches(key) && File(blobs, key).isFile

    internal fun putBlock(key: String, bytes: ByteArray, path: String): Int {
        require(BLOCK_ID.matches(key)) { "Invalid block key: $key" }
        val file = File(blobs, key)
        if (!file.isFile) {
            disk.write(dir, file, bytes, label = path)
        }
        return bytes.size
    }

    internal fun writeBody(id: String, parts: List<BodyPart>): Int {
        require(BLOCK_ID.matches(id) || REQUEST_ID.matches(id)) { "Invalid request id: $id" }
        val json = Json.encodeToString(parts).toByteArray(Charsets.UTF_8)
        disk.write(dir, File(bodyDir, "$id.json"), json, label = "requests/$id.json")
        return json.size
    }

    internal fun writeReply(id: String, bytes: ByteArray) {
        require(BLOCK_ID.matches(id) || REQUEST_ID.matches(id)) { "Invalid request id: $id" }
        disk.write(dir, File(bodyDir, "$id.reply.json"), bytes, label = "requests/$id.reply.json")
    }

    fun bodyPage(id: String, offset: Int = 0, limit: Int = 32_768): Page = disk.read(dir) {
        if (!BLOCK_ID.matches(id) && !REQUEST_ID.matches(id)) return@read Page("", hasMore = false)
        val manifest = File(bodyDir, "$id.json")
        if (!manifest.isFile) return@read Page("", hasMore = false)
        val parts = runCatching { Json.decodeFromString<List<BodyPart>>(manifest.readText(Charsets.UTF_8)) }.getOrDefault(emptyList())
        val combined = buildString {
            for (part in parts) {
                if (!BLOCK_ID.matches(part.blob)) continue
                val blob = File(blobs, part.blob)
                if (blob.isFile) {
                    append(part.path).append(":\n")
                    append(blob.readText(Charsets.UTF_8)).append('\n')
                }
            }
        }
        val safeOffset = offset.coerceIn(0, combined.length)
        val end = (safeOffset + limit).coerceAtMost(combined.length)
        Page(combined.substring(safeOffset, end), hasMore = end < combined.length)
    }

    fun rows(): List<TraceRow> = disk.read(dir) {
        val out = ArrayList<TraceRow>()
        val files = spansDir.listFiles()?.filter { it.isFile && it.extension == "pb" }?.sortedBy { it.name }.orEmpty()
        for (f in files) {
            val span = runCatching { Span.parseFrom(f.readBytes()) }.getOrNull() ?: continue
            val attrs = span.attributesList.associate { it.key to it.value }
            val idHex = span.spanId.toByteArray().joinToString("") { "%02x".format(it) }
            out.add(
                TraceRow(
                    id = idHex,
                    name = span.name,
                    step = attrs[LocalSpan.ATTR_STEP]?.intValue,
                    attempt = attrs[LocalSpan.ATTR_ATTEMPT]?.intValue,
                    status = span.status.code.name,
                    input = attrs[LocalSpan.ATTR_INPUT_TOKENS]?.intValue,
                    cached = attrs[LocalSpan.ATTR_CACHED_TOKENS]?.intValue,
                    output = attrs[LocalSpan.ATTR_OUTPUT_TOKENS]?.intValue,
                    durationMs = ((span.endTimeUnixNano - span.startTimeUnixNano) / 1_000_000L).coerceAtLeast(0L),
                    difference = attrs[LocalSpan.ATTR_DIFFERENCE]?.stringValue,
                    contextChange = attrs[LocalSpan.ATTR_CONTEXT_CHANGE]?.stringValue,
                    captured = attrs[LocalSpan.ATTR_CAPTURED]?.boolValue ?: false,
                    toolCallId = attrs[LocalSpan.ATTR_TOOL_CALL_ID]?.stringValue,
                ),
            )
        }
        out
    }

    fun save(out: OutputStream, includeBodies: Boolean = true) = disk.read(dir) {
        ZipOutputStream(out).use { zip ->
            dir.walkTopDown().filter { it.isFile }.forEach { f ->
                val rel = f.relativeTo(dir).invariantSeparatorsPath
                if (!includeBodies && (rel.startsWith("blocks/") || rel.startsWith("requests/"))) {
                    return@forEach
                }
                zip.putNextEntry(ZipEntry(rel))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    companion object {
        internal val BLOCK_ID: Regex = Regex("""^[0-9a-f]{64}$""")
        internal val REQUEST_ID: Regex = Regex("""^[A-Za-z0-9_-]{1,128}$""")
    }
}
