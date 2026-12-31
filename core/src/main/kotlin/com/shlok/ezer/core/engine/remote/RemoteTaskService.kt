package com.shlok.ezer.core.engine.remote

import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID

sealed class RemoteTaskError(val code: Code, message: String) : Exception(message) {
    enum class Code { INVALID_ARGUMENT, NOT_FOUND, GONE, CONFLICT, UNAVAILABLE }

    class General(code: Code, message: String, val apiCode: String? = null) : RemoteTaskError(code, message)
    class NoSuchTask(val id: String) : RemoteTaskError(Code.NOT_FOUND, "No remote task with id $id")
    class NoSuchRecord(val id: String) : RemoteTaskError(Code.NOT_FOUND, "No remote task or run record with id $id")
    class BadConversation : RemoteTaskError(Code.INVALID_ARGUMENT, "conversation must be one returned by an earlier remote task (looks like mcp-<uuid>)")
    class NeedsPhone : RemoteTaskError(Code.CONFLICT, RemoteStatus.ON_PHONE_NOTE)
    class QuestionClosed : RemoteTaskError(Code.CONFLICT, "The question is no longer open; check the task's status.")
}

data class RemoteWait(val task: RemoteTask, val changed: Boolean)
data class RemoteCancellation(val taskId: String, val accepted: Boolean, val status: String? = null)
data class RemoteSteerReceipt(val taskId: String, val messageId: String)

data class RemoteFileChunk(val offset: Long, val bytes: ByteArray, val size: Long) {
    val nextOffset: Long? get() = if (offset + bytes.size < size) offset + bytes.size else null
}

data class RemoteExportChunk(val chunk: RemoteFileChunk, val sha256: String)

class RemoteTaskService(
    private val tasks: RemoteTasks,
    private val pollMs: Long = 250L,
    private val records: RunExportSource? = null,
    private val monotonicMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val sharedExportCache: ExportCache = ExportCache(),
) {
    internal data class ExportCacheKey(val owner: String, val id: String, val jsonl: Boolean)
    internal data class ExportCacheEntry(val bytes: ByteArray, val sha256: String, val atMs: Long)

    /** A record is fetched in pieces. This keeps the last ones, so that not every piece makes the whole of it again. */
    class ExportCache {
        private val map = object : LinkedHashMap<ExportCacheKey, ExportCacheEntry>(8, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ExportCacheKey, ExportCacheEntry>?): Boolean =
                size > EXPORT_CACHE_MAX
        }

        internal fun get(key: ExportCacheKey, nowMs: Long): ExportCacheEntry? = synchronized(map) {
            val e = map[key]
            if (e != null && nowMs - e.atMs <= EXPORT_CACHE_TTL_MS) e else null
        }

        internal fun put(key: ExportCacheKey, entry: ExportCacheEntry) = synchronized(map) {
            map.values.removeAll { entry.atMs - it.atMs > EXPORT_CACHE_TTL_MS }
            map[key] = entry
        }
    }

    private var exportOwner: String = RemoteOwnership.UNSCOPED

    internal fun withExportOwner(owner: String): RemoteTaskService {
        exportOwner = owner
        return this
    }

    val fileAccess: RemoteTaskFiles? get() = tasks.fileAccess
    val exportEnabled: Boolean get() = records != null

    fun start(
        goal: String,
        conversation: String? = null,
        requestId: String? = null,
        attachments: List<String> = emptyList(),
    ): RemoteTask = fileIO {
        val clean = if (goal.isBlank() && attachments.isNotEmpty()) "" else required(goal, "goal", MAX_GOAL)
        if (attachments.isNotEmpty() && fileAccess == null) invalid("This phone does not support task attachments")
        val thread = conversation?.trim()?.ifEmpty { null }
        if (thread != null && !isConversation(thread)) throw RemoteTaskError.BadConversation()
        if (requestId != null && !isUuid(requestId)) invalid("request_id must be a canonical lowercase UUID")
        if (attachments.any { !UPLOAD_ID.matches(it) }) invalid("Invalid attachment ID")
        when (val outcome = tasks.start(clean, thread, requestId, attachments)) {
            is StartOutcome.Started -> outcome.task
            is StartOutcome.Refused -> throw RemoteTaskError.General(RemoteTaskError.Code.UNAVAILABLE, outcome.message)
        }
    }

    fun createUpload(name: String, size: Long): String = fileIO { files().uploads.create(name, size) }

    fun appendUpload(id: String, offset: Long, bytes: ByteArray): Long = fileIO { files().uploads.append(id, offset, bytes) }

    fun discardUpload(id: String) = files().uploads.discard(id)

    fun readFile(taskId: String, fileId: String, offset: Long): RemoteFileChunk {
        val access = files()
        val task = get(taskId)
        val file = task.files.firstOrNull { it.id == fileId }
            ?: throw RemoteTaskError.General(RemoteTaskError.Code.NOT_FOUND, "No such file in this task", "file_not_found")
        if (offset !in 0..file.size) invalid("Invalid file offset")
        return RemoteFileChunk(offset, fileIO { access.read(task.id, file, offset) }, file.size)
    }

    private fun files(): RemoteTaskFiles = fileAccess
        ?: throw RemoteTaskError.General(RemoteTaskError.Code.NOT_FOUND, "Task files are unavailable", "unsupported")

    private fun <T> fileIO(work: () -> T): T = try {
        work()
    } catch (_: IOException) {
        throw RemoteTaskError.General(RemoteTaskError.Code.CONFLICT, "The file could not be read or stored on the phone", "file_unavailable")
    }

    fun get(id: String): RemoteTask {
        val clean = id.trim()
        if (clean.isEmpty()) invalid("task_id is required and must be a string")
        return tasks.get(clean) ?: throw RemoteTaskError.NoSuchTask(clean)
    }

    fun list(limit: Int = DEFAULT_LIST): List<RemoteTask> {
        if (limit !in 1..MAX_LIST) {
            invalid("limit must be between 1 and $MAX_LIST")
        }
        return tasks.list(limit)
    }

    fun page(limit: Int = DEFAULT_LIST, before: String? = null): RemoteTaskPage {
        if (limit !in 1..MAX_LIST) {
            invalid("limit must be between 1 and $MAX_LIST")
        }
        if (before != null && before.length !in 1..MAX_CURSOR_LEN) {
            invalid("Invalid pagination cursor")
        }
        return tasks.page(limit, before)
    }

    fun export(id: String): RunRecordExport.Payload {
        val src = records ?: throw RemoteTaskError.General(RemoteTaskError.Code.UNAVAILABLE, "Run export is unavailable")
        return when (val found = src.load(id.trim())) {
            is RunExportLookup.Missing -> throw RemoteTaskError.NoSuchRecord(id)
            is RunExportLookup.Gone -> throw RemoteTaskError.General(
                RemoteTaskError.Code.GONE,
                "Run record ${found.runId} for task ${found.taskId} is no longer available",
            )
            is RunExportLookup.Found -> RunRecordExport.of(found.record)
        }
    }

    fun exportChunk(id: String, jsonl: Boolean, offset: Long): RemoteExportChunk {
        val key = ExportCacheKey(exportOwner, id.trim(), jsonl)
        val now = monotonicMs()
        val cached = sharedExportCache.get(key, now)
        val entry = cached ?: run {
            val payload = export(id)
            val text = if (jsonl) payload.jsonl else payload.json.toString()
            val bytes = text.toByteArray(StandardCharsets.UTF_8)
            val sha = sha256Hex(bytes)
            val isPartial = (payload.json["partial"] as? JsonPrimitive)?.booleanOrNull == true
            ExportCacheEntry(bytes, sha, now).also { fresh ->
                if (!isPartial) sharedExportCache.put(key, fresh)
            }
        }
        val size = entry.bytes.size.toLong()
        if (offset !in 0..size) invalid("Invalid export offset")
        val end = minOf(size, offset + EXPORT_CHUNK_BYTES).toInt()
        val slice = entry.bytes.copyOfRange(offset.toInt(), end)
        return RemoteExportChunk(RemoteFileChunk(offset, slice, size), entry.sha256)
    }

    suspend fun wait(id: String, timeoutS: Int = DEFAULT_WAIT_S): RemoteWait {
        val start = get(id)
        if (timeoutS !in 1..MAX_WAIT_S) invalid("timeout_s must be between 1 and $MAX_WAIT_S")
        val initialStatus = RemoteStatus.of(start.state)
        if (RemoteStatus.finished(initialStatus)) return RemoteWait(start, changed = false)
        var waited = 0L
        val limit = timeoutS * 1000L
        var last = start
        while (true) {
            val remaining = limit - waited
            if (remaining <= 0L) return RemoteWait(last, changed = false)
            val step = minOf(pollMs, remaining)
            delay(step)
            waited += step
            val cur = tasks.get(start.id) ?: return RemoteWait(last, changed = false)
            val curStatus = RemoteStatus.of(cur.state)
            if (curStatus != initialStatus || RemoteStatus.finished(curStatus)) {
                return RemoteWait(cur, changed = curStatus != initialStatus)
            }
            last = cur
        }
    }

    fun answer(id: String, text: String): String {
        val task = get(id)
        val clean = required(text, "text", MAX_ANSWER)
        when (val status = RemoteStatus.of(task.state)) {
            RemoteStatus.WAITING_FOR_ANSWER -> Unit
            RemoteStatus.WAITING_ON_PHONE -> throw RemoteTaskError.NeedsPhone()
            else -> conflict("Task ${task.id} is not waiting for an answer (status $status).")
        }
        if (!tasks.answer(task.id, clean)) throw RemoteTaskError.QuestionClosed()
        return task.id
    }

    fun steer(id: String, text: String): RemoteSteerReceipt {
        val task = get(id)
        val clean = required(text, "text", MAX_STEER)
        when (val status = RemoteStatus.of(task.state)) {
            RemoteStatus.RUNNING -> Unit
            RemoteStatus.WAITING_ON_PHONE -> throw RemoteTaskError.NeedsPhone()
            else -> conflict("Task ${task.id} is not running (status $status). " +
                "Answer an open question or wait for it to run; steering does not start or resume a task.")
        }
        val messageId = tasks.steer(task.id, clean)
            ?: conflict("The task no longer accepts instructions; check its status. No new task was started.")
        return RemoteSteerReceipt(task.id, messageId)
    }

    fun cancel(id: String): RemoteCancellation {
        val task = get(id)
        val status = RemoteStatus.of(task.state)
        return if (RemoteStatus.finished(status)) RemoteCancellation(task.id, accepted = false, status = status)
        else RemoteCancellation(task.id, accepted = tasks.cancel(task.id))
    }

    private fun required(value: String, name: String, max: Int): String {
        val clean = value.trim()
        if (clean.isEmpty()) invalid("$name is required and must be a non-empty string")
        if (clean.length > max) invalid("$name is too long (at most $max characters)")
        return clean
    }

    private fun invalid(message: String): Nothing = throw RemoteTaskError.General(RemoteTaskError.Code.INVALID_ARGUMENT, message)

    private fun conflict(message: String): Nothing = throw RemoteTaskError.General(RemoteTaskError.Code.CONFLICT, message)

    companion object {
        const val DEFAULT_WAIT_S = 20
        const val MAX_WAIT_S = 50
        const val DEFAULT_LIST = 10
        const val MAX_LIST = 50
        const val MAX_GOAL = 4_000
        const val MAX_ANSWER = 2_000
        const val MAX_STEER = 4_000
        const val EXPORT_CHUNK_BYTES = 512 * 1024
        private const val MAX_CURSOR_LEN = 256
        private const val EXPORT_CACHE_MAX = 2
        private const val EXPORT_CACHE_TTL_MS = 60_000L

        private val UPLOAD_ID = Regex("[A-Za-z0-9_-]+")
        private val UUID_RE = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

        fun newConversation(): String = "mcp-${UUID.randomUUID()}"

        fun isConversation(id: String): Boolean =
            id.startsWith("mcp-") && isUuid(id.removePrefix("mcp-"))

        private fun isUuid(s: String): Boolean = UUID_RE.matches(s)

        private fun sha256Hex(bytes: ByteArray): String {
            val d = MessageDigest.getInstance("SHA-256").digest(bytes)
            val hex = CharArray(d.size * 2)
            val chars = "0123456789abcdef"
            for (i in d.indices) {
                val v = d[i].toInt() and 0xff
                hex[i * 2] = chars[v ushr 4]
                hex[i * 2 + 1] = chars[v and 0x0f]
            }
            return String(hex)
        }
    }
}
