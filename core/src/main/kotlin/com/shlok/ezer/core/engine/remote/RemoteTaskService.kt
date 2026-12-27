package com.shlok.ezer.core.engine.remote

import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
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
    ): RemoteTask {
        val cleanGoal = goal.trim()
        if (cleanGoal.length > MAX_GOAL) {
            throw RemoteTaskError.General(RemoteTaskError.Code.INVALID_ARGUMENT, "goal must be at most $MAX_GOAL characters")
        }
        if (cleanGoal.isBlank() && attachments.isEmpty()) {
            throw RemoteTaskError.General(RemoteTaskError.Code.INVALID_ARGUMENT, "goal must not be empty")
        }
        val conv = if (conversation == null) {
            newConversation()
        } else if (isConversation(conversation)) {
            conversation
        } else {
            throw RemoteTaskError.BadConversation()
        }
        if (requestId != null && !isUuid(requestId)) {
            throw RemoteTaskError.General(RemoteTaskError.Code.INVALID_ARGUMENT, "request_id must be a canonical lowercase UUID")
        }
        return when (val outcome = tasks.start(cleanGoal, conv, requestId, attachments)) {
            is StartOutcome.Started -> outcome.task
            is StartOutcome.Refused -> throw RemoteTaskError.General(RemoteTaskError.Code.UNAVAILABLE, outcome.message)
        }
    }

    fun createUpload(name: String, size: Long): String {
        val fa = fileAccess ?: throw RemoteTaskError.General(RemoteTaskError.Code.NOT_FOUND, "Task files are unavailable", "unsupported")
        return fa.uploads.create(name, size)
    }

    fun appendUpload(id: String, offset: Long, bytes: ByteArray): Long {
        val fa = fileAccess ?: throw RemoteTaskError.General(RemoteTaskError.Code.NOT_FOUND, "Task files are unavailable", "unsupported")
        return fa.uploads.append(id, offset, bytes)
    }

    fun discardUpload(id: String) {
        val fa = fileAccess ?: throw RemoteTaskError.General(RemoteTaskError.Code.NOT_FOUND, "Task files are unavailable", "unsupported")
        fa.uploads.discard(id)
    }

    fun readFile(taskId: String, fileId: String, offset: Long): RemoteFileChunk {
        if (offset < 0L) {
            throw RemoteTaskError.General(RemoteTaskError.Code.INVALID_ARGUMENT, "Invalid file offset")
        }
        val fa = fileAccess ?: throw RemoteTaskError.General(RemoteTaskError.Code.NOT_FOUND, "Task files are unavailable", "unsupported")
        val task = tasks.get(taskId) ?: throw RemoteTaskError.NoSuchTask(taskId)
        val file = task.files.firstOrNull { it.id == fileId }
            ?: throw RemoteTaskError.General(RemoteTaskError.Code.NOT_FOUND, "No such file in this task", "file_not_found")
        if (offset > file.size) {
            throw RemoteTaskError.General(RemoteTaskError.Code.INVALID_ARGUMENT, "Invalid file offset")
        }
        val bytes = try {
            fa.read(taskId, file, offset)
        } catch (e: RemoteTaskError) {
            throw e
        } catch (_: Exception) {
            throw RemoteTaskError.General(RemoteTaskError.Code.CONFLICT, "The file could not be read or stored on the phone", "file_unavailable")
        }
        return RemoteFileChunk(offset, bytes, file.size)
    }

    fun get(id: String): RemoteTask = tasks.get(id) ?: throw RemoteTaskError.NoSuchTask(id)

    fun list(limit: Int = DEFAULT_LIST): List<RemoteTask> {
        if (limit !in 1..MAX_LIST) {
            throw RemoteTaskError.General(RemoteTaskError.Code.INVALID_ARGUMENT, "limit must be between 1 and $MAX_LIST")
        }
        return tasks.list(limit)
    }

    fun page(limit: Int = DEFAULT_LIST, before: String? = null): RemoteTaskPage {
        if (limit !in 1..MAX_LIST) {
            throw RemoteTaskError.General(RemoteTaskError.Code.INVALID_ARGUMENT, "limit must be between 1 and $MAX_LIST")
        }
        if (before != null && before.length !in 1..MAX_CURSOR_LEN) {
            throw RemoteTaskError.General(RemoteTaskError.Code.INVALID_ARGUMENT, "Invalid pagination cursor")
        }
        return tasks.page(limit, before)
    }

    fun export(id: String): RunRecordExport.Payload {
        val src = records ?: throw RemoteTaskError.General(RemoteTaskError.Code.UNAVAILABLE, "Run export is unavailable")
        return when (val found = src.load(id)) {
            is RunExportLookup.Missing -> throw RemoteTaskError.NoSuchRecord(id)
            is RunExportLookup.Gone -> throw RemoteTaskError.General(
                RemoteTaskError.Code.GONE,
                "Run record ${found.runId} for task ${found.taskId} is no longer available",
            )
            is RunExportLookup.Found -> RunRecordExport.of(found.record)
        }
    }

    fun exportChunk(id: String, jsonl: Boolean, offset: Long): RemoteExportChunk {
        if (offset < 0L) {
            throw RemoteTaskError.General(RemoteTaskError.Code.INVALID_ARGUMENT, "Invalid export offset")
        }
        val key = ExportCacheKey(exportOwner, id, jsonl)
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
        if (offset > size) {
            throw RemoteTaskError.General(RemoteTaskError.Code.INVALID_ARGUMENT, "Invalid export offset")
        }
        val end = minOf(size, offset + EXPORT_CHUNK_BYTES).toInt()
        val slice = entry.bytes.copyOfRange(offset.toInt(), end)
        return RemoteExportChunk(RemoteFileChunk(offset, slice, size), entry.sha256)
    }

    suspend fun wait(id: String, timeoutS: Int = DEFAULT_WAIT_S): RemoteWait {
        if (timeoutS !in 0..MAX_WAIT_S) {
            throw RemoteTaskError.General(RemoteTaskError.Code.INVALID_ARGUMENT, "timeout_s must be between 0 and $MAX_WAIT_S")
        }
        val start = tasks.get(id) ?: throw RemoteTaskError.NoSuchTask(id)
        val initialStatus = RemoteStatus.of(start.state)
        if (RemoteStatus.finished(initialStatus) || timeoutS == 0) {
            return RemoteWait(start, changed = false)
        }
        var waited = 0L
        val limit = timeoutS * 1000L
        var last = start
        while (true) {
            val remaining = limit - waited
            if (remaining <= 0L) return RemoteWait(last, changed = false)
            val step = minOf(pollMs, remaining)
            delay(step)
            waited += step
            val cur = tasks.get(id) ?: return RemoteWait(last, changed = false)
            val curStatus = RemoteStatus.of(cur.state)
            if (curStatus != initialStatus || RemoteStatus.finished(curStatus)) {
                return RemoteWait(cur, changed = curStatus != initialStatus)
            }
            last = cur
        }
    }

    fun answer(id: String, text: String): String {
        val cleanText = text.trim()
        if (cleanText.isBlank() || cleanText.length > MAX_ANSWER) {
            throw RemoteTaskError.General(RemoteTaskError.Code.INVALID_ARGUMENT, "answer must be 1..$MAX_ANSWER characters")
        }
        val task = tasks.get(id) ?: throw RemoteTaskError.NoSuchTask(id)
        val status = RemoteStatus.of(task.state)
        if (status == RemoteStatus.WAITING_ON_PHONE) throw RemoteTaskError.NeedsPhone()
        if (status != RemoteStatus.WAITING_FOR_ANSWER) {
            throw RemoteTaskError.General(RemoteTaskError.Code.CONFLICT, "Task is not waiting for an answer")
        }
        if (!tasks.answer(id, cleanText)) throw RemoteTaskError.QuestionClosed()
        return id
    }

    fun steer(id: String, text: String): RemoteSteerReceipt {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) {
            throw RemoteTaskError.General(RemoteTaskError.Code.INVALID_ARGUMENT, "task id must not be empty")
        }
        val cleanText = text.trim()
        if (cleanText.isBlank() || cleanText.length > MAX_STEER) {
            throw RemoteTaskError.General(RemoteTaskError.Code.INVALID_ARGUMENT, "message must be 1..$MAX_STEER characters")
        }
        val task = tasks.get(cleanId) ?: throw RemoteTaskError.NoSuchTask(cleanId)
        val status = RemoteStatus.of(task.state)
        if (status == RemoteStatus.WAITING_ON_PHONE) throw RemoteTaskError.NeedsPhone()
        if (status != RemoteStatus.RUNNING) {
            throw RemoteTaskError.General(RemoteTaskError.Code.CONFLICT, "Task is not running")
        }
        val messageId = tasks.steer(cleanId, cleanText)
            ?: throw RemoteTaskError.General(RemoteTaskError.Code.CONFLICT, "Task is not running")
        return RemoteSteerReceipt(cleanId, messageId)
    }

    fun cancel(id: String): RemoteCancellation {
        val task = tasks.get(id) ?: throw RemoteTaskError.NoSuchTask(id)
        val status = RemoteStatus.of(task.state)
        if (RemoteStatus.finished(status)) {
            return RemoteCancellation(id, accepted = false, status = status)
        }
        val ok = tasks.cancel(id)
        return RemoteCancellation(id, accepted = ok, status = if (ok) null else status)
    }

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
        private const val EXPORT_CACHE_MAX = 8
        private const val EXPORT_CACHE_TTL_MS = 60_000L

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
