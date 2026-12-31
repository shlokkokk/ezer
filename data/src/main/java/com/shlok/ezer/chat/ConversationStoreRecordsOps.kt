package com.shlok.ezer.chat

import com.shlok.ezer.contracts.SharedFile
import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.talk.NoticeTurn
import com.shlok.ezer.core.engine.workspace.DamagedFiles
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import com.shlok.ezer.core.model.usage.ConversationUsage
import java.io.File

internal fun ConversationStore.usageSnapshotImpl(id: String): ConversationUsage {
    val saved = usageFile(id)
    if (saved.isFile) return usageJson.decodeFromString(ConversationUsage.serializer(), saved.readText())
    val branch = branchOrigin(id)
    val inherited = branch?.let { it.parentTurn + if (it.afterTurn) 1 else 0 } ?: 0
    val history = turns(id).drop(inherited).filterNot(NoticeTurn::isNotice)
    if (history.isEmpty()) return ConversationUsage()
    val summaries = metrics.byIds(history.mapNotNull { it.runId }.toSet()).values
    // Historical summaries lack cache-report coverage and may omit calls made after a task ended.
    return ConversationUsage(
        input = summaries.sumOf { it.allInputTokens ?: it.inputTokens },
        output = summaries.sumOf { it.allOutputTokens ?: it.outputTokens },
        partial = true,
    )
}

internal fun ConversationStore.applyUsageUpdateImpl(id: String, change: (ConversationUsage) -> ConversationUsage): Boolean {
    if (safe(id) in deleted) return false
    val old = usageSnapshot(id)
    val next = change(old)
    if (old == next) return false
    dir.mkdirs()
    AtomicFiles.write(usageFile(id), usageJson.encodeToString(ConversationUsage.serializer(), next), durable = false)
    return true
}

internal fun ConversationStore.copyBranchImpl(
    sourceId: String,
    targetId: String,
    turn: Int,
    includeTurn: Boolean,
    title: String?,
    origin: BranchOrigin?,
): Boolean {
    val source = file(sourceId)
    if (!source.isFile) return false
    val records = read(source) ?: return false
    if (turn !in records.indices) return false
    if (file(targetId).exists()) return false
    deleted -= safe(targetId)
    write(targetId, records.take(if (includeTurn) turn + 1 else turn))
    title?.let { writeTitle(targetId, it) }
    pageOrigin(sourceId)?.let { setPageOrigin(targetId, it) }
    persona(sourceId)?.let { setPersona(targetId, it.personaId) }
    projectId(sourceId)?.let { setProject(targetId, it) }
    settings(sourceId).takeIf { it != ConversationSettings() }?.let { setSettings(targetId, it) }
    origin?.let { writeBranchOriginImpl(targetId, it) }
    return true
}

internal fun ConversationStore.writeBranchOriginImpl(conversationId: String, origin: BranchOrigin) {
    dir.mkdirs()
    ConversationMetadata.writeBranchOrigin(branchFile(conversationId), origin)
    touch(conversationId) { it.copy(branch = branchOrigin(conversationId)) }
}

internal fun ConversationStore.recordCallImpl(conversationId: String, call: ConversationCall) {
    if (safe(conversationId) in deleted) return
    val next = calls(conversationId).upsert(call)
    dir.mkdirs()
    val ok = ConversationMetadata.writeCalls(callsFile(conversationId), next)
    if (ok) _changes.tryEmit(conversationId)
}

internal fun ConversationStore.allRecordsImpl(settingsSuffix: String): ConversationStore.RecordsSnapshot {
    val exists = runCatching { dir.exists() }.getOrElse { return ConversationStore.RecordsSnapshot(emptyList(), true) }
    if (!exists) return ConversationStore.RecordsSnapshot(emptyList(), false)
    val files = runCatching {
        dir.listFiles { f -> f.isFile && f.name.endsWith(".json") && !f.name.endsWith(settingsSuffix) }
    }.getOrNull() ?: return ConversationStore.RecordsSnapshot(emptyList(), true)
    var failed = false
    val conversations = files.sortedBy { it.name }.mapNotNull { f ->
        val records = runCatching { read(f) }.getOrNull()
        if (records == null) {
            failed = true
            null
        } else f.nameWithoutExtension to records
    }
    return ConversationStore.RecordsSnapshot(conversations, failed)
}

/** As [ConversationStore.append], but a turn of the same run that is already there is replaced where it stands. */
internal fun ConversationStore.put(conversationId: String, turn: Turn, files: List<SharedFile>, runEpoch: Long?): Boolean =
    synchronized(this) { appendImpl(conversationId, turn, files, runEpoch, replace = true) }

internal fun ConversationStore.appendImpl(
    conversationId: String,
    turn: Turn,
    files: List<SharedFile>,
    runEpoch: Long?,
    replace: Boolean = false,
): Boolean = com.shlok.ezer.diag.traceSection("Ezer:ConversationStore.append") {
    if (runEpoch != null && runEpoch != readEpoch(conversationId)) return@traceSection false
    bumpArchiveVersion(conversationId)
    deleted -= safe(conversationId)
    archiveFile(conversationId).delete()
    touch(conversationId) { it.copy(archivedAt = null) }
    val f = file(conversationId)
    val prior = if (f.isFile) read(f) else emptyList()
    if (prior == null) {
        DamagedFiles.quarantine(f, DamagedFiles.Quarantine.RenameCorrupt, dedupe = false)
    }
    val pendingEdit = pendingEditMetadata.remove(conversationId)
    val withEdit = if (pendingEdit != null && pendingEdit.first == turn.userText && pendingEdit.second.isNotEmpty()) {
        turn.copy(editHistory = pendingEdit.second.takeLast(ConversationStore.MAX_EDIT_HISTORY))
    } else turn
    val stored = if (withEdit.atMs == null) withEdit.copy(atMs = clock()) else withEdit
    val records = prior.orEmpty()
    val at = if (replace && stored.runId != null) records.indexOfLast { it.first.runId == stored.runId } else -1
    write(conversationId, if (at < 0) ConversationRecords.insertByTime(records, stored to files) else records.toMutableList().also {
        it[at] = stored.copy(editHistory = stored.editHistory.ifEmpty { records[at].first.editHistory }) to files
    })
    true
}

internal fun ConversationStore.stripMemoryImpl(ids: Set<String>?) {
    ensureIndex()
    synchronized(this) {
        val targets = metas!!.entries.map { it.key to it.value }.filter { (id, stat) ->
            val m = runCatching { withBody(id, stat) }.getOrDefault(stat)
            m.saved && (!m.bodyKnown || m.memoryIds.isNotEmpty()) && (ids == null || !m.bodyKnown || m.memoryIds.any { it in ids })
        }.map { it.first }
        targets.forEach { id ->
            val records = read(file(id)) ?: return@forEach
            val stripped = ConversationRecords.stripMemoryIds(records, ids)
            if (stripped != records) {
                val f = file(id)
                val modified = f.lastModified()
                write(id, stripped)
                // Nothing was said, so the chat keeps its date and its place in the list.
                if (f.setLastModified(modified)) touch(id) { it.copy(updatedAt = f.lastModified()) }
            }
        }
    }
}

internal fun ConversationStore.writeImpl(conversationId: String, all: List<Pair<Turn, List<SharedFile>>>) {
    bumpArchiveVersion(conversationId)
    messageTimes.remove(file(conversationId).name)
    dir.mkdirs()
    AtomicFiles.write(
        file(conversationId),
        ConversationCodec.encode(all),
        durable = true,
        move = AtomicFiles.Move.Rename,
        fallback = AtomicFiles.Fallback.WriteDirect,
    )
    touch(conversationId) { it.withRecords(all, file(conversationId).lastModified()) }
    _changes.tryEmit(conversationId)
}

internal fun ConversationStore.writeTitleImpl(conversationId: String, title: String): Boolean {
    val t = title.trim()
    if (t.isEmpty() || safe(conversationId) in deleted) return false
    dir.mkdirs()
    val ok = runCatching { titleFile(conversationId).writeText(t) }.isSuccess
    touch(conversationId) { it.copy(title = title(conversationId)) }
    if (ok) _changes.tryEmit(conversationId)
    return ok
}

internal fun ConversationStore.setPinnedImpl(conversationId: String, pinned: Boolean, at: Long): Boolean {
    if (safe(conversationId) in deleted) return false
    bumpArchiveVersion(conversationId)
    val f = pinFile(conversationId)
    val ok = if (pinned) {
        dir.mkdirs()
        runCatching { f.writeText(at.toString()) }.isSuccess
    } else !f.exists() || f.delete()
    touch(conversationId) { it.copy(pinnedAt = pinnedAt(conversationId)) }
    if (ok) _changes.tryEmit(conversationId)
    return ok
}

internal fun ConversationStore.setArchivedImpl(conversationId: String, archived: Boolean, at: Long): Boolean {
    if (safe(conversationId) in deleted) return false
    bumpArchiveVersion(conversationId)
    val f = archiveFile(conversationId)
    val ok = if (archived) {
        dir.mkdirs()
        runCatching { f.writeText(at.toString()) }.isSuccess
    } else {
        val removed = !f.exists() || f.delete()
        if (removed && dir.isDirectory) runCatching { restoreFile(conversationId).writeText(at.toString()) }
        removed
    }
    touch(conversationId) { it.copy(archivedAt = archivedAt(conversationId), restoredAt = restoredAt(conversationId)) }
    if (ok) _changes.tryEmit(conversationId)
    return ok
}

/** Like [ConversationStore.exists], for an id from outside: one with other characters than an id has is never a chat. */
fun ConversationStore.hasSaved(id: String): Boolean = id.isNotEmpty() && safe(id) == id && exists(id)

/** What this chat chose, or for a task given by the main chat what that one chose. */
fun ConversationStore.runApproval(conversationId: String): ApprovalMode? {
    (pendingSettings(conversationId) ?: settings(conversationId)).approval?.let { return it }
    val parent = deskParent(conversationId)?.takeIf { it != conversationId } ?: return null
    return (pendingSettings(parent) ?: settings(parent)).approval
}

/**
 * The task records that go when this chat is deleted. A branch keeps the ids of the turns it was copied with, so what another branch, or the
 * chat it came from, still shows is not among them.
 */
fun ConversationStore.runsOnlyIn(id: String): Set<String> {
    val own = turns(id).mapNotNullTo(LinkedHashSet()) { it.runId }
    val isBranch = branchFile(id).isFile
    val main = file(id)
    dir.listFiles().orEmpty().forEach { other ->
        if (own.isEmpty()) return own
        if (other.extension != "json" || other == main || !(isBranch || File(dir, "${other.nameWithoutExtension}.branch").isFile)) return@forEach
        val text = other.readText()
        own.removeAll { it in text }
    }
    return own
}
