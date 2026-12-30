package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.engine.workspace.WorkspacePaths as SandboxPaths
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID

data class TaskFile(
    val id: String,
    val name: String,
    val size: Long,
    val sha256: String? = null,
)

data class Upload(
    val name: String,
    val size: Long,
    val path: File,
)

interface RemoteTaskFiles {
    val uploads: RemoteUploads
    fun scope(owner: String): RemoteTaskFiles = ScopedRemoteTaskFiles(this, owner)
    fun start(conversation: String, goal: String, files: List<Upload>, launch: (String) -> RemoteTask): RemoteTask
    fun read(taskId: String, file: TaskFile, offset: Long): ByteArray
}

interface RemoteUploads {
    fun scope(owner: String): RemoteUploads = this
    fun create(name: String, size: Long): String
    fun append(id: String, offset: Long, bytes: ByteArray): Long
    fun discard(id: String)
    fun <T> consume(ids: List<String>, use: (List<Upload>) -> T): T
}

internal class ScopedRemoteTaskFiles(
    private val delegate: RemoteTaskFiles,
    private val owner: String,
) : RemoteTaskFiles {
    override val uploads: RemoteUploads get() = delegate.uploads.scope(owner)

    override fun start(conversation: String, goal: String, files: List<Upload>, launch: (String) -> RemoteTask): RemoteTask =
        delegate.start(conversation, goal, files, launch)

    override fun read(taskId: String, file: TaskFile, offset: Long): ByteArray =
        delegate.read(taskId, file, offset)

    override fun scope(owner: String): RemoteTaskFiles = ScopedRemoteTaskFiles(delegate, owner)
}

class PendingUploads(
    private val directory: File,
    private val reserveFree: Long = 0L,
    private val now: () -> Long = System::currentTimeMillis,
) : RemoteUploads {
    internal data class Entry(val owner: String, val upload: Upload, var touched: Long)

    private val entries = LinkedHashMap<String, Entry>()

    init {
        directory.mkdirs()
        directory.listFiles()?.forEach { if (it.isFile) it.delete() }
    }

    override fun scope(owner: String): RemoteUploads = object : RemoteUploads {
        override fun scope(owner: String): RemoteUploads = this@PendingUploads.scope(owner)
        override fun create(name: String, size: Long): String = createFor(owner, name, size)
        override fun append(id: String, offset: Long, bytes: ByteArray): Long = appendFor(owner, id, offset, bytes)
        override fun discard(id: String) = discardFor(owner, id)
        override fun <T> consume(ids: List<String>, use: (List<Upload>) -> T): T = consumeFor(owner, ids, use)
    }

    override fun create(name: String, size: Long): String = createFor(RemoteOwnership.UNSCOPED, name, size)

    override fun append(id: String, offset: Long, bytes: ByteArray): Long = appendFor(RemoteOwnership.UNSCOPED, id, offset, bytes)

    override fun discard(id: String) = discardFor(RemoteOwnership.UNSCOPED, id)

    override fun <T> consume(ids: List<String>, use: (List<Upload>) -> T): T = consumeFor(RemoteOwnership.UNSCOPED, ids, use)

    @Synchronized
    internal fun createFor(owner: String, name: String, size: Long): String {
        val current = now()
        sweep(current)
        if (name.length > MAX_NAME_LEN || !SandboxPaths.plainName(name)) {
            throw RemoteTaskError.General(RemoteTaskError.Code.INVALID_ARGUMENT, "Invalid attachment name or size")
        }
        if (size < 0L || size > MAX_BYTES) {
            throw RemoteTaskError.General(RemoteTaskError.Code.INVALID_ARGUMENT, "Invalid attachment name or size")
        }
        val ownerEntries = entries.values.filter { it.owner == owner }
        if (ownerEntries.size >= MAX_PENDING) {
            throw RemoteTaskError.General(RemoteTaskError.Code.CONFLICT, "Pending attachments exceed the transfer limit")
        }
        val ownerBytes = ownerEntries.sumOf { it.upload.size }
        val totalBytes = entries.values.sumOf { it.upload.size }
        if (ownerBytes + size > MAX_BYTES || totalBytes + size > MAX_BYTES) {
            throw RemoteTaskError.General(RemoteTaskError.Code.CONFLICT, "Pending attachments exceed the transfer limit")
        }
        if (directory.usableSpace - size < reserveFree) {
            throw RemoteTaskError.General(RemoteTaskError.Code.CONFLICT, "Not enough free space for this attachment")
        }
        val id = UUID.randomUUID().toString()
        val file = File(directory, id)
        if (!file.createNewFile()) {
            throw RemoteTaskError.General(RemoteTaskError.Code.CONFLICT, "Could not create upload")
        }
        entries[id] = Entry(owner, Upload(name, size, file), current)
        return id
    }

    @Synchronized
    internal fun appendFor(owner: String, id: String, offset: Long, bytes: ByteArray): Long {
        val current = now()
        sweep(current)
        if (bytes.isEmpty() || bytes.size > CHUNK_BYTES) {
            throw RemoteTaskError.General(RemoteTaskError.Code.INVALID_ARGUMENT, "Invalid attachment chunk size")
        }
        val entry = entries[id] ?: throw RemoteTaskError.General(RemoteTaskError.Code.NOT_FOUND, "Upload not found or expired")
        if (entry.owner != owner) {
            throw RemoteTaskError.General(RemoteTaskError.Code.NOT_FOUND, "Upload not found or expired")
        }
        val file = entry.upload.path
        val len = file.length()
        if (offset != len || bytes.size > entry.upload.size - offset) {
            throw RemoteTaskError.General(RemoteTaskError.Code.CONFLICT, "Attachment offset or size changed")
        }
        if (directory.usableSpace - bytes.size < reserveFree) {
            throw RemoteTaskError.General(RemoteTaskError.Code.CONFLICT, "Not enough free space for this attachment")
        }
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(offset)
            raf.write(bytes)
        }
        entry.touched = current
        return offset + bytes.size
    }

    @Synchronized
    internal fun discardFor(owner: String, id: String) {
        val entry = entries[id] ?: return
        if (entry.owner != owner) return
        entries.remove(id)
        entry.upload.path.delete()
    }

    internal fun <T> consumeFor(owner: String, ids: List<String>, use: (List<Upload>) -> T): T {
        if (ids.size !in 1..MAX_FILES || ids.size != ids.toSet().size) {
            throw RemoteTaskError.General(RemoteTaskError.Code.INVALID_ARGUMENT, "Invalid attachment selection")
        }
        val chosen = synchronized(this) {
            val current = now()
            sweep(current)
            val list = ArrayList<Entry>(ids.size)
            for (id in ids) {
                val e = entries[id] ?: throw RemoteTaskError.General(RemoteTaskError.Code.NOT_FOUND, "Upload not found or expired")
                if (e.owner != owner) {
                    throw RemoteTaskError.General(RemoteTaskError.Code.NOT_FOUND, "Upload not found or expired")
                }
                list.add(e)
            }
            val total = list.sumOf { it.upload.size }
            if (total > MAX_BYTES) {
                throw RemoteTaskError.General(RemoteTaskError.Code.CONFLICT, "Attachments exceed the transfer limit")
            }
            for (e in list) {
                if (!e.upload.path.isFile || e.upload.path.length() != e.upload.size) {
                    throw RemoteTaskError.General(RemoteTaskError.Code.CONFLICT, "Attachment upload is incomplete")
                }
            }
            for (id in ids) entries.remove(id)
            list.map { it.upload }
        }
        return try {
            use(chosen)
        } finally {
            for (u in chosen) {
                u.path.delete()
            }
        }
    }

    private fun sweep(current: Long) {
        val it = entries.entries.iterator()
        while (it.hasNext()) {
            val e = it.next().value
            if (current - e.touched > EXPIRY_MS || !e.upload.path.isFile) {
                e.upload.path.delete()
                it.remove()
            }
        }
    }

    companion object {
        const val MAX_FILES = 9
        const val MAX_BYTES = 200L * 1024L * 1024L
        const val CHUNK_BYTES = 128 * 1024
        const val EXPIRY_MS = 30L * 60_000L
        private const val MAX_PENDING = 32
        private const val MAX_NAME_LEN = 255
    }
}
