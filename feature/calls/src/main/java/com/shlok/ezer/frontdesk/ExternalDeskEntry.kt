package com.shlok.ezer.frontdesk

import android.content.Context
import android.net.Uri
import com.shlok.ezer.cap.sandbox.SandboxDirs
import com.shlok.ezer.cap.sandbox.workspaceKeyOf
import com.shlok.ezer.chat.AndroidBranchWorkspace
import com.shlok.ezer.chat.BranchWorkspace
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.chat.DeskLine
import com.shlok.ezer.chat.DeskTurnSink
import com.shlok.ezer.chat.DeskTurns
import com.shlok.ezer.chat.RetryAttachmentStatus
import com.shlok.ezer.contracts.SharedFile
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.cap.sandbox.ShareRules
import com.shlok.ezer.core.engine.agent.talk.AttachmentLines
import com.shlok.ezer.core.engine.agent.talk.DeskTurn
import com.shlok.ezer.core.engine.frontdesk.DeskEvent
import com.shlok.ezer.core.engine.frontdesk.DeskFeed
import com.shlok.ezer.core.engine.frontdesk.DeskReport
import com.shlok.ezer.core.engine.frontdesk.DeskSurface
import com.shlok.ezer.core.engine.frontdesk.DeskTaskView
import com.shlok.ezer.core.engine.frontdesk.DeskTranscript
import com.shlok.ezer.core.engine.remote.ClientHolds
import com.shlok.ezer.core.engine.remote.ExternalDesk
import com.shlok.ezer.core.engine.remote.Handovers
import com.shlok.ezer.core.engine.remote.RemoteUploads
import com.shlok.ezer.core.engine.remote.Upload
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.calls
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

class ExternalDeskEntry(
    private val context: Context,
    private val conversations: ConversationStore,
    private val desks: DeskRegistry,
    private val deskTurns: DeskTurns,
    private val buildTextDeskBrain: (conversationId: String, mainOverride: com.shlok.ezer.settings.ModelChoice?, via: String?) -> com.shlok.ezer.core.engine.frontdesk.DeskBrain?,
    override val uploads: RemoteUploads?,
    private val handovers: Handovers,
    private val work: ChatWork,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : ExternalDesk {
    private val latest = LatestConversations(File(context.filesDir, "external-desk/latest.json"))
    private val pending = PendingDeskReplies(conversations)

    
    private val holds = ClientHolds(File(context.filesDir, "external-desk/holds.json"))
    private val writes = DeskWriteFailures()
    private val takeover = Takeover(handovers, work, pending::replying)

    companion object {
        private const val TAG = "EzerExternalDesk"
        private const val INBOX = "inbox"
        private const val CHUNK = 128 * 1024
        private const val LIST_SIZE = 20

        
        const val DESK_RECHECK_MS = 100L

        fun chunk(input: java.io.InputStream, offset: Long, max: Int = CHUNK): ByteArray {
            var skip = offset
            while (skip > 0) {
                val n = input.skip(skip)
                if (n <= 0) { if (input.read() < 0) return ByteArray(0); skip-- } else skip -= n
            }
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (out.size() < max) {
                val n = input.read(buf, 0, minOf(buf.size, max - out.size()))
                if (n < 0) break
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }

        fun idOf(prefix: String, key: String): String =
            prefix + MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).take(6).joinToString("") { "%02x".format(it) }

        fun kindOf(name: String): String = when {
            mimeOf(name).startsWith("image/") -> "image"
            mimeOf(name).startsWith("video/") -> "video"
            mimeOf(name).startsWith("audio/") -> "audio"
            else -> "file"
        }

        fun mimeOf(name: String): String =
            android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
    }

    private fun saveFailed(): Nothing = throw ExternalDesk.Refused(S.calls.externalSaveFailed)

    private fun checkWrite(caller: ExternalDesk.Caller, id: String, run: String? = null) {
        if (writes.take(caller.key, id, run)) saveFailed()
    }

    override fun holdMs(caller: ExternalDesk.Caller): Long = holds.holdMs(caller.key)

    override fun gaveUp(caller: ExternalDesk.Caller, afterMs: Long) {
        holds.gaveUp(caller.key, afterMs)
    }

    override fun waited(caller: ExternalDesk.Caller, ms: Long) {
        holds.waited(caller.key, ms)
    }

    /** A chat that is too long for one answer comes in parts, and the note says so to clients that read only the text or only the fields. */
    private fun reply(id: String, delta: DeskFeed.Delta, replying: Boolean = false, note: String? = null) = ExternalDesk.Reply(
        id, delta.text, delta.cursor.encode(), replying,
        listOfNotNull(note, if (delta.more) S.calls.externalMore else null).joinToString("\n\n").ifEmpty { null },
    )

    override suspend fun send(
        caller: ExternalDesk.Caller, text: String, conversation: String?, new: Boolean, attachments: List<String>, waitMs: Long,
    ): ExternalDesk.Reply {
        if (text.isBlank() && attachments.isEmpty()) throw ExternalDesk.Refused(S.calls.externalNothingToSend)
        val target = withContext(Dispatchers.IO) { target(caller, conversation, new) }
        val line = target.line
        val id = line.conversationId
        checkWrite(caller, id)
        // Asking Ezer for something means that Ezer works on it again.
        val note = target.note ?: lostNote(caller, id)
        handovers.giveBack(id, caller.key)
        val before = target.before
        val brain = if (attachments.isEmpty()) {
            buildTextDeskBrain(id, conversations.runMainChoice(id), caller.label)
                ?: throw ExternalDesk.Refused(S.calls.externalNoModel)
        } else null
        latest.remember(caller.key, id)
        line.remember(text)
        line.name(text.ifBlank { attachments.joinToString() })
        val runId = DeskTurn.RUN_PREFIX + UUID.randomUUID()
        val startedAt = System.currentTimeMillis()
        val write = if (brain != null) {
            writes.launch(scope, caller.key, id, runId) {
                line.queue.withLock { line.reply(brain, text, runId, startedAt, object : DeskTurnSink {}, via = caller.label) }
            }
        } else {
            val files = withContext(Dispatchers.IO) { importUploads(id, attachments) }
            val goal = AttachmentLines.composeBytes(text, files)
            writes.launch(scope, caller.key, id, runId) {
                val (tasks, failure) = line.dispatchFiles(line.remember(text), text.ifBlank { files.first().first.substringAfterLast('/') }) { child ->
                    copyInto(id, child, files)?.let { AttachmentLines.composeBytes(text, it) }
                }
                line.queue.withLock {
                    line.persist(Turn(goal, "", DeskTurn.STATUS, note = failure, runId = runId, atMs = startedAt, deskTasks = tasks, via = caller.label))
                }
            }
        }
        pending.track(id, line.epoch, write.job)
        val done = withTimeoutOrNull(waitMs) { write.job.join() } != null
        if (done) {
            if (write.failed) {
                writes.take(caller.key, id, runId)
                saveFailed()
            }
            checkWrite(caller, id, runId)
        }
        val after = withContext(Dispatchers.IO) { snapshot(id) }
        val delta = DeskFeed.since(after.rows, after.views, before.cursor)
        return reply(id, delta, replying = !done, note = note)
    }

    override suspend fun read(caller: ExternalDesk.Caller, conversation: String, cursor: String?, waitMs: Long): ExternalDesk.Reply {
        if (!withContext(Dispatchers.IO) { pending.available(conversation) }) {
            checkWrite(caller, conversation)
            throw ExternalDesk.Refused(S.calls.externalConversationGone)
        }
        lostNote(caller, conversation)?.let { note ->
            val now = withContext(Dispatchers.IO) { snapshot(conversation) }
            val delta = DeskFeed.since(now.rows, now.views, DeskFeed.Cursor.decode(cursor))
            return reply(conversation, delta, replying = pending.replying(conversation), note = note)
        }
        val since = DeskFeed.Cursor.decode(cursor)
        val deadline = System.currentTimeMillis() + waitMs
        val surface = Follower(conversation)
        var handle: AutoCloseable? = null
        var desk: com.shlok.ezer.core.engine.frontdesk.FrontDesk? = null
        try {
            while (true) {
                if (desk == null) {
                    desk = withContext(Dispatchers.IO) {
                        desks.existing(conversation)
                            ?: if (conversations.exists(conversation)) desks.desk(conversation) else null
                    }
                }
                val currentDesk = desk
                if (handle == null && currentDesk != null && currentDesk.attached.value == null) handle = currentDesk.attach(surface)
                val now = withContext(Dispatchers.IO) { snapshot(conversation) }
                checkWrite(caller, conversation)
                val delta = DeskFeed.since(now.rows, now.views, since)
                val left = deadline - System.currentTimeMillis()
                if (delta.urgent || left <= 0) {
                    return reply(conversation, delta, replying = pending.replying(conversation))
                }
                val changes = conversations.changes.filter { it == conversation }.map { }
                val failureChanges = writes.changes(caller.key, conversation)
                if (currentDesk != null) {
                    withTimeoutOrNull(left) {
                        merge(changes, currentDesk.active.filter { it != now.views }.map { }, failureChanges).first()
                    }
                } else {
                    withTimeoutOrNull(minOf(left, DESK_RECHECK_MS)) { merge(changes, failureChanges).first() }
                }
            }
        } finally {
            handle?.close()
        }
    }

    override suspend fun takeOver(caller: ExternalDesk.Caller, conversation: String?, waitMs: Long): ExternalDesk.Reply {
        val id = conversation ?: handovers.state.value.offered ?: throw ExternalDesk.Refused(S.calls.externalNothingOffered)
        if (!withContext(Dispatchers.IO) { pending.available(id) }) {
            handovers.forget(id)
            throw ExternalDesk.Refused(S.calls.externalConversationGone)
        }
        when (takeover.take(id, caller, Takeover.waitMs(waitMs))) {
            Takeover.Result.StillBusy -> throw ExternalDesk.Refused(S.calls.externalStillStopping)
            Takeover.Result.TakenBack -> throw ExternalDesk.Refused(S.calls.externalTakenBack)
            Takeover.Result.Yours -> Unit
        }
        latest.remember(caller.key, id)
        val now = withContext(Dispatchers.IO) { snapshot(id) }
        val all = DeskFeed.since(now.rows, now.views, null)
        return reply(id, all, note = S.calls.externalYours)
    }

    override suspend fun giveBack(caller: ExternalDesk.Caller, conversation: String, done: String, waitMs: Long): ExternalDesk.Reply =
        send(caller, S.calls.externalDone(done = done.trim()), conversation, false, emptyList(), waitMs)

    private fun lostNote(caller: ExternalDesk.Caller, conversation: String): String? =
        if (handovers.lost(conversation, caller.key)) S.calls.externalTakenBack else null

    override fun list(caller: ExternalDesk.Caller): List<ExternalDesk.Line> =
        conversations.listPage(0, LIST_SIZE).map { s ->
            val turns = runCatching { conversations.turns(s.id) }.getOrDefault(emptyList())
            ExternalDesk.Line(
                s.id, s.title, turns.firstOrNull()?.via, s.updatedAt,
                desks.existing(s.id)?.active?.value?.let(DeskTranscript::active),
            )
        }

    override fun file(conversation: String, id: String, offset: Long, maxPicture: Int): ExternalDesk.FileChunk {
        val item = items(conversation, records(conversation)).firstOrNull { it.item.id == id } ?: throw ExternalDesk.Refused(S.calls.externalFileGone)
        return item.read(offset, maxPicture)
    }

    
    private class Target(val line: DeskLine, val note: String?, val before: Snapshot)

    
    private fun target(caller: ExternalDesk.Caller, asked: String?, new: Boolean): Target {
        val existing = when {
            asked != null -> asked.takeIf { conversations.deskParent(it) == null }
            new -> null
            else -> latest.of(caller.key)
        }
        if (existing != null) {
            existingLine(existing)?.let { line ->
                snapshotIfCurrent(line)?.let { return Target(line, null, it) }
            }
            return freshTarget(caller, S.calls.externalConversationReplaced)
        }
        return freshTarget(caller, if (asked != null) S.calls.externalConversationReplaced else null)
    }

    
    private fun existingLine(id: String): DeskLine? {
        val epoch = conversations.epoch(id)
        if (!pending.available(id)) return null
        val line = deskTurns.line(id)
        return line.takeIf { it.epoch == epoch && conversations.epoch(id) == epoch }
    }

    private fun snapshotIfCurrent(line: DeskLine): Snapshot? {
        val id = line.conversationId
        if (conversations.epoch(id) != line.epoch) return null
        val snap = snapshot(id)
        return snap.takeIf { conversations.epoch(id) == line.epoch }
    }

    private fun freshTarget(caller: ExternalDesk.Caller, note: String?): Target {
        val line = deskTurns.line(fresh(caller))
        return Target(line, note, snapshot(line.conversationId))
    }

    private fun fresh(caller: ExternalDesk.Caller): String = conversations.newConversation().also { latest.remember(caller.key, it) }

    private class Snapshot(val rows: List<DeskTranscript.Row>, val views: List<DeskTaskView>) {
        val cursor get() = DeskFeed.cursor(rows, views)
    }

    private fun snapshot(conversation: String): Snapshot {
        val records = records(conversation)
        val rows = items(conversation, records).groupBy { it.turn }.let { byTurn ->
            records.mapIndexed { i, (turn, _) -> DeskTranscript.Row(turn, byTurn[i].orEmpty().map { it.item }) }
        }
        val views = desks.existing(conversation)?.active?.value.orEmpty()
        return Snapshot(rows, views)
    }

    private fun records(conversation: String): List<Pair<Turn, List<SharedFile>>> =
        runCatching { conversations.records(conversation) }.getOrDefault(emptyList())

    
    private fun items(conversation: String, records: List<Pair<Turn, List<SharedFile>>>): List<Located> = records.flatMapIndexed { i, (turn, files) ->
        val workspaces = listOf(conversation) + turn.deskTasks
        files.map { f -> Located(i, DeskTranscript.Item(idOf("f", f.uri), f.name, f.size, kindOf(f.name)), uri = f.uri) } +
            turn.photos.map { located(i, "image", it.path, workspaces) } +
            turn.videos.map { located(i, "video", it.path, workspaces) } +
            turn.audios.map { located(i, "audio", it.path, workspaces) }
    }

    private fun located(turn: Int, kind: String, path: String, workspaces: List<String>) =
        Located(turn, DeskTranscript.Item(idOf(kind.take(1), path + workspaces.joinToString()), path.substringAfterLast('/'), null, kind), path = path, workspaces = workspaces)

    
    private inner class Located(
        val turn: Int, val item: DeskTranscript.Item, val uri: String? = null, val path: String? = null, val workspaces: List<String> = emptyList(),
    ) {
        fun read(offset: Long, maxPicture: Int): ExternalDesk.FileChunk {
            val mime = mimeOf(item.name)
            val picture = mime.startsWith("image/")
            uri?.let { u ->
                fun open() = context.contentResolver.openInputStream(Uri.parse(u)) ?: throw java.io.FileNotFoundException(u)
                if (picture) return readable { DeskPictures.read(item.name, mime, item.size, maxPicture, ::open) } ?: throw ExternalDesk.Refused(S.calls.externalFileGone)
                val size = item.size ?: 0
                val bytes = runCatching { open().use { chunk(it, offset) } }.getOrNull() ?: throw ExternalDesk.Refused(S.calls.externalFileGone)
                return ExternalDesk.FileChunk(item.name, mime, size, null, offset, bytes, (offset + bytes.size).takeIf { it < size })
            }
            val dirs = SandboxDirs(context)
            val rel = path!!.removePrefix("/workspace/")
            workspaces.forEach { ws ->
                fun open() = dirs.gate.openRead(dirs.workspace(workspaceKeyOf(context, ws)), rel)
                val read = readable {
                    if (picture) DeskPictures.read(item.name, mime, open().use { it.size }, maxPicture) {
                        val f = open()
                        object : java.io.FilterInputStream(f.input()) { override fun close() = f.close() }
                    } else open().use { f ->
                        val bytes = f.read(offset, minOf(CHUNK.toLong(), (f.size - offset).coerceAtLeast(0)).toInt())
                        ExternalDesk.FileChunk(item.name, mime, f.size, null, offset, bytes, (offset + bytes.size).takeIf { it < f.size })
                    }
                }
                if (read != null) return read
            }
            throw ExternalDesk.Refused(S.calls.externalFileGone)
        }

        private fun readable(read: () -> ExternalDesk.FileChunk): ExternalDesk.FileChunk? =
            runCatching(read).onFailure { if (it is ExternalDesk.Refused) throw it }.getOrNull()
    }

    
    private fun importUploads(conversation: String, ids: List<String>): List<Pair<String, Long>> {
        val dirs = SandboxDirs(context)
        val root = dirs.workspace(workspaceKeyOf(context, conversation))
        return uploadsOrRefuse().consume(ids) { list: List<Upload> ->
            kotlinx.coroutines.runBlocking {
                dirs.tree.shared {
                    list.map { u ->
                        val (name, out) = dirs.gate.createNumbered(root, INBOX, ShareRules.fitName(u.name.takeIf(ShareRules::plainName) ?: "file"))
                        out.use { g -> u.path.inputStream().use { "/workspace/$INBOX/$name" to it.copyTo(g.output()) } }
                    }
                }
            }
        }
    }

    private fun uploadsOrRefuse(): RemoteUploads = uploads ?: throw ExternalDesk.Refused(S.calls.externalNoFiles)

    
    private suspend fun copyInto(parent: String, child: String, files: List<Pair<String, Long>>): List<Pair<String, Long>>? {
        val maxBytes = maxOf(BranchWorkspace.DEFAULT_MAX_BYTES, files.sumOf { it.second })
        val copied = AndroidBranchWorkspace(context).copyInboxForRetry(parent, child, files.map { it.first }, maxBytes)
        if (copied.size != files.size || copied.any { it.status != RetryAttachmentStatus.COPIED || it.sizeBytes == null }) return null
        return copied.map { it.path to it.sizeBytes!! }
    }

    
    private inner class Follower(private val conversation: String) : DeskSurface {
        private val rows = DeskNotifier(conversations) { }

        override suspend fun deliver(report: DeskReport): Boolean {
            if (report.event is DeskEvent.NeedsAction) return false
            runCatching { rows.record(conversation, report) }.onFailure { EzerLog.w(TAG, "could not write a report row", it) }
            return true
        }
    }
}

private class LatestConversations(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private var map: MutableMap<String, String>? = null

    @Synchronized fun of(key: String): String? = load()[key]

    @Synchronized fun remember(key: String, conversation: String) {
        val m = load()
        if (m[key] == conversation) return
        m[key] = conversation
        try {
            file.parentFile?.mkdirs()
            com.shlok.ezer.core.engine.workspace.FileSaver.write(file, json.encodeToString(MapSerializer(String.serializer(), String.serializer()), m), durable = false)
        } catch (_: java.io.IOException) {
        }
    }

    private fun load(): MutableMap<String, String> = map ?: runCatching {
        json.decodeFromString<Map<String, String>>(file.readText()).toMutableMap()
    }.getOrDefault(mutableMapOf()).also { map = it }
}
