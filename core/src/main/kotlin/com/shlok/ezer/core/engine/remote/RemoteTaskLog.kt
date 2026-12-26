package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.run.record.Redactor
import com.shlok.ezer.core.workspace.AtomicFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

enum class RemoteTransport { Usb, Network, Relay }

@Serializable
data class RemoteTaskLogEntry(
    val atMs: Long,
    val transport: RemoteTransport,
    val source: String,
    val summary: String,
    val taskId: String,
)

class RemoteTaskLog(
    private val file: File,
    private val max: Int = MAX,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val entries = mutableListOf<RemoteTaskLogEntry>()

    init {
        if (file.isFile) {
            try {
                val parsed = json.decodeFromString<List<RemoteTaskLogEntry>>(file.readText())
                entries.addAll(parsed.takeLast(max))
            } catch (_: Exception) {
            }
        }
    }

    @Synchronized
    fun list(): List<RemoteTaskLogEntry> = entries.asReversed().toList()

    @Synchronized
    fun record(transport: RemoteTransport, source: String, goal: String, taskId: String) {
        if (entries.any { it.taskId == taskId }) return
        entries.add(RemoteTaskLogEntry(clock(), transport, source, summary(goal), taskId))
        while (entries.size > max) entries.removeAt(0)
        persist()
    }

    @Synchronized
    fun clear() {
        entries.clear()
        persist()
    }

    private fun persist() {
        file.parentFile?.mkdirs()
        AtomicFiles.write(file, json.encodeToString(entries).toByteArray(Charsets.UTF_8), durable = false)
    }

    companion object {
        const val MAX = 100
        const val SUMMARY_CHARS = 200
        const val FILE = "remote_task_log.json"

        fun summary(goal: String): String {
            val clean = Redactor.text(goal).replace(Regex("\\s+"), " ").trim()
            if (clean.length <= SUMMARY_CHARS) return clean
            var cut = SUMMARY_CHARS
            if (cut > 0 && Character.isHighSurrogate(clean[cut - 1])) cut--
            return clean.substring(0, cut) + "…"
        }

        fun origin(req: HttpRequest): Pair<RemoteTransport, String> = when {
            req.remote.isAnyLocalAddress -> RemoteTransport.Relay to req.source.removePrefix("relay|")
            req.accessOwner == RemoteOwnership.USB -> RemoteTransport.Usb to ""
            else -> RemoteTransport.Network to (req.remote.hostAddress ?: "?")
        }
    }
}

class LoggedRemoteTasks(
    private val delegate: RemoteTasks,
    private val log: RemoteTaskLog,
    private val transport: RemoteTransport,
    private val source: String,
) : RemoteTasks {
    override val fileAccess: RemoteTaskFiles? get() = delegate.fileAccess
    override fun scope(owner: String): RemoteTasks = LoggedRemoteTasks(delegate.scope(owner), log, transport, source)

    override fun start(goal: String, conversation: String, requestId: String?, attachments: List<String>): StartOutcome {
        val outcome = delegate.start(goal, conversation, requestId, attachments)
        if (outcome is StartOutcome.Started) {
            log.record(transport, source, goal, outcome.task.id)
        }
        return outcome
    }

    override fun get(id: String): RemoteTask? = delegate.get(id)
    override fun list(limit: Int): List<RemoteTask> = delegate.list(limit)
    override fun page(limit: Int, before: String?): RemoteTaskPage = delegate.page(limit, before)
    override fun answer(id: String, text: String): Boolean = delegate.answer(id, text)
    override fun steer(id: String, text: String): String? = delegate.steer(id, text)
    override fun cancel(id: String): Boolean = delegate.cancel(id)
}
