package com.shlok.ezer.core.remote

import com.shlok.ezer.core.model.takeWhole
import com.shlok.ezer.core.run.record.Redactor
import com.shlok.ezer.core.workspace.AtomicFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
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

class RemoteTaskLog(private val file: File, private val max: Int = MAX, private val clock: () -> Long = System::currentTimeMillis) {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(RemoteTaskLogEntry.serializer())

    
    @Synchronized fun list(): List<RemoteTaskLogEntry> = read().asReversed()

    
    @Synchronized fun record(transport: RemoteTransport, source: String, goal: String, taskId: String) {
        val all = read()
        if (all.any { it.taskId == taskId }) return
        val entry = RemoteTaskLogEntry(clock(), transport, source, summary(goal), taskId)
        write((all + entry).takeLast(max))
    }

    @Synchronized fun clear() { file.delete() }

    private fun read(): List<RemoteTaskLogEntry> =
        if (!file.exists()) emptyList() else runCatching { json.decodeFromString(serializer, file.readText()) }.getOrDefault(emptyList())

    private fun write(entries: List<RemoteTaskLogEntry>) {
        file.parentFile?.mkdirs()
        AtomicFiles.write(file, json.encodeToString(serializer, entries), durable = false,
            move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.DeleteAndRetry)
    }

    companion object {
        const val MAX = 100
        const val SUMMARY_CHARS = 200
        const val FILE = "remote_task_log.json"

        fun summary(goal: String): String {
            val clean = Redactor.text(goal).replace(Regex("\\s+"), " ").trim()
            return if (clean.length <= SUMMARY_CHARS) clean else clean.takeWhole(SUMMARY_CHARS) + "…"
        }

        
        fun origin(req: HttpRequest): Pair<RemoteTransport, String> = when {
            req.remote.isAnyLocalAddress -> RemoteTransport.Relay to req.source.removePrefix("relay|")
            req.accessOwner == RemoteOwnership.USB -> RemoteTransport.Usb to ""
            else -> RemoteTransport.Network to (req.remote.hostAddress ?: "")
        }
    }
}

internal class LoggedRemoteTasks(
    private val delegate: RemoteTasks,
    private val log: RemoteTaskLog,
    private val transport: RemoteTransport,
    private val source: String,
) : RemoteTasks by delegate {
    override fun start(goal: String, conversation: String?, requestId: String?, attachments: List<String>): StartOutcome {
        val outcome = delegate.start(goal, conversation, requestId, attachments)
        if (outcome is StartOutcome.Started) runCatching { log.record(transport, source, goal, outcome.task.id) }
        return outcome
    }
}
