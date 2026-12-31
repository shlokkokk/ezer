package com.shlok.ezer.chat

import android.content.Context
import com.shlok.ezer.contracts.ConversationAccess
import com.shlok.ezer.contracts.SharedFile
import com.shlok.ezer.core.agent.GeneratedAudio
import com.shlok.ezer.core.agent.GeneratedPhoto
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.talk.NoticeTurn
import com.shlok.ezer.core.engine.memory.MemoryNote
import com.shlok.ezer.core.engine.memory.NoteKind
import com.shlok.ezer.core.engine.model.ConversationMeter
import com.shlok.ezer.core.engine.run.record.RunMetricsStore
import com.shlok.ezer.core.engine.skills.SkillNote
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import com.shlok.ezer.core.model.usage.ConversationUsage
import com.shlok.ezer.settings.ModelChoice
import com.shlok.ezer.settings.PersonaStore
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

class ConversationStore(
    internal val dir: File,
    internal val clock: () -> Long = System::currentTimeMillis,
    private val readConversation: (File) -> String = { it.readText() },
) : ConversationAccess {
    constructor(context: Context) : this(File(context.filesDir, "conversations"))

    override fun newConversation(): String = UUID.randomUUID().toString()

    // Separate invalidation: model requests must not reload the transcript, reorder chats or reset auto-archive.
    private val usageRevision = MutableStateFlow(0L)
    internal val metrics = RunMetricsStore(File(dir.parentFile, RunMetricsStore.FILE_NAME))
    internal val usageJson = Json { ignoreUnknownKeys = true }

    fun observeUsage(id: String): Flow<ConversationUsage> =
        usageRevision.map { usageSnapshot(id) }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun meter(id: String) = ConversationMeter { change -> updateUsage(id, change) }

    internal fun usageFile(id: String) = File(dir, "${file(id).name}.usage")

    @Synchronized
    internal fun usageSnapshot(id: String): ConversationUsage = usageSnapshotImpl(id)

    @Synchronized
    private fun updateUsage(id: String, change: (ConversationUsage) -> ConversationUsage) {
        var changed = applyUsageUpdateImpl(id, change)
        availableDeskParent(id)?.takeIf { it != safe(id) }?.let { parent ->
            if (applyUsageUpdateImpl(parent, change)) changed = true
        }
        if (changed) usageRevision.value++
    }

    internal val _changes = MutableSharedFlow<String>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    
    val changes: SharedFlow<String> = _changes.asSharedFlow()

    private val _deletions = MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    
    val deletions: SharedFlow<String> = _deletions.asSharedFlow()

    
    private val _current = MutableStateFlow(readCurrent())

    val current: StateFlow<CurrentChat?> = _current.asStateFlow()

    fun currentChat(): CurrentChat? = _current.value

    
    @Synchronized
    fun setCurrent(chat: CurrentChat?) {
        val target = when (chat) {
            is CurrentChat.Open -> if (safe(chat.id) in deleted) null else CurrentChat.Open(shownConversation(chat.id))
            else -> chat
        }
        if (target == _current.value) return
        dir.mkdirs()
        runCatching {
            when (target) {
                null -> currentFile().delete()
                CurrentChat.Fresh -> currentFile().writeText(CURRENT_FRESH)
                is CurrentChat.Open -> currentFile().writeText(safe(target.id))
            }
        }
        _current.value = target
    }

    private fun readCurrent(): CurrentChat? {
        val f = currentFile().takeIf { it.isFile } ?: return null
        val text = runCatching { f.readText().trim() }.getOrNull().orEmpty()
        return when {
            text.isEmpty() -> null
            text == CURRENT_FRESH -> CurrentChat.Fresh
            else -> safe(text).takeIf(String::isNotEmpty)?.let { id ->
                CurrentChat.Open(deskParent(id)?.takeIf { file(it).isFile } ?: id)
            }
        }
    }

    
    fun list(includeArchived: Boolean = false): List<ConversationSummary> =
        com.shlok.ezer.diag.traceSection("Ezer:ConversationStore.list") {
            listPage(0, Int.MAX_VALUE, includeArchived = includeArchived)
        }

    
    val search: ConversationSearch = ConversationSearch(::file) { read(it)?.map { record -> record.first } }

    
    fun listPage(
        offset: Int,
        limit: Int,
        pending: List<ConversationSummary> = emptyList(),
        includeArchived: Boolean = false,
    ): List<ConversationSummary> = com.shlok.ezer.diag.traceSection("Ezer:ConversationStore.listPage") {
        ensureIndex()
        synchronized(this) {
            val idx = metas!!
            val unsaved = pending.asSequence()
                .filter { p -> idx[safe(p.id)]?.let { withBody(safe(p.id), it) }?.first == null }
                .filter { includeArchived || idx[safe(it.id)]?.archivedAt == null }
                .filterNot { hiddenIn(idx, it.id) }
            val saved = idx.entries.filter { it.value.saved }.map { it.key to it.value }
                .sortedWith(compareByDescending<Pair<String, Meta>> { it.second.updatedAt }.thenBy { "${it.first}.json" })
                .asSequence().mapNotNull { (id, stat) ->
                    val m = withBody(id, stat)
                    if (m.first == null) return@mapNotNull null
                    if (hiddenIn(idx, id)) return@mapNotNull null
                    if (!includeArchived && m.archivedAt != null) return@mapNotNull null
                    ConversationSummary(id, m.title ?: m.first!!, m.updatedAt, m.pinnedAt, m.page, m.branch, m.archivedAt, m.restoredAt, m.projectId,
                        via = m.firstVia)
                }
            (unsaved + saved).drop(offset).take(limit).toList()
        }
    }

    
    fun listForConsole(limit: Int): List<ConversationSummary> {
        val page = listPage(0, limit)
        return synchronized(this) { page.map { s -> s.copy(turnCount = metas?.get(s.id)?.let { withBody(s.id, it) }?.turnCount ?: 0) } }
    }

    
    internal data class Meta(
        val saved: Boolean = false,
        
        val bodyKnown: Boolean = false,
        val first: String? = null,
        val turnCount: Int = 0,
        val updatedAt: Long = 0L,
        val memoryIds: Set<String> = emptySet(),
        val title: String? = null,
        val pinnedAt: Long? = null,
        val page: PageOrigin? = null,
        val branch: BranchOrigin? = null,
        val archivedAt: Long? = null,
        val restoredAt: Long? = null,
        val projectId: String? = null,
        val deskParent: String? = null,
        val mainConfigId: String? = null,
        
        val firstVia: String? = null,
    )

    
    internal var metas: MutableMap<String, Meta>? = null
    
    private var touchedWhileLoading: MutableSet<String>? = null

    internal fun Meta.withRecords(records: List<Pair<Turn, List<SharedFile>>>?, modified: Long) = copy(
        saved = true, bodyKnown = true, first = records?.firstOrNull()?.first?.userText, firstVia = records?.firstOrNull()?.first?.via,
        turnCount = records?.size ?: 0, updatedAt = modified,
        memoryIds = records.orEmpty().flatMapTo(mutableSetOf()) { (t, _) -> t.memoryNotes.map { it.memoryId } + t.usedMemory },
    )

    private fun mainConfigId(id: String) = (settings(id).main as? ModelChoice.Model)?.configId

    
    internal fun withBody(id: String, m: Meta): Meta {
        if (m.bodyKnown || !m.saved) return m
        val f = file(id)
        val modified = f.lastModified()
        val size = f.length()
        val records = read(f)
        records?.takeIf { it.isNotEmpty() }?.maxOf { it.first.atMs ?: modified }?.let { time ->
            messageTimes[f.name] = MessageTime(modified, size, time)
        }
        return m.withRecords(records, modified).also { next -> metas?.let { if (it.containsKey(id)) it[id] = next } }
    }

    
    private fun readMeta(id: String): Meta {
        val f = file(id)
        val base = if (f.isFile) Meta(saved = true, updatedAt = f.lastModified()) else Meta()
        return base.copy(
            title = title(id), pinnedAt = pinnedAt(id), page = pageOrigin(id), branch = branchOrigin(id),
            archivedAt = archivedAt(id), restoredAt = restoredAt(id), projectId = projectId(id),
            deskParent = deskParent(id), mainConfigId = mainConfigId(id),
        )
    }

    
    internal fun ensureIndex() {
        synchronized(this) {
            if (metas != null) return
            if (touchedWhileLoading == null) touchedWhileLoading = mutableSetOf()
        }
        val ids = dir.list().orEmpty().mapNotNullTo(sortedSetOf()) { n -> n.substringBefore('.', "").takeIf(String::isNotEmpty) }
        val built = mutableMapOf<String, Meta>()
        ids.forEach { id -> readMeta(id).takeIf { it != Meta() }?.let { built[id] = it } }
        synchronized(this) {
            if (metas != null) return
            touchedWhileLoading.orEmpty().forEach { id ->
                val m = if (id in deleted) Meta() else readMeta(id)
                if (m == Meta()) built.remove(id) else built[id] = m
            }
            touchedWhileLoading = null
            metas = built
        }
    }

    
    internal fun touch(id: String, change: (Meta) -> Meta) {
        val key = safe(id)
        touchedWhileLoading?.add(key)
        val map = metas ?: return
        val next = change(map[key] ?: Meta())
        if (next == Meta()) map.remove(key) else map[key] = next
    }

    
    private fun hiddenIn(idx: Map<String, Meta>, id: String): Boolean {
        val parent = idx[safe(id)]?.deskParent ?: return false
        return isDeskParentAvailable(parent) { idx[parent]?.saved == true }
    }

    
    @Synchronized
    override fun title(conversationId: String): String? = ConversationMetadata.readText(titleFile(conversationId))

    
    internal val deleted = mutableSetOf<String>()
    private val archiveVersions = mutableMapOf<String, Long>()
    internal data class MessageTime(val modified: Long, val size: Long, val time: Long?)
    internal val messageTimes = mutableMapOf<String, MessageTime>()
    internal fun bumpArchiveVersion(id: String) {
        val key = safe(id)
        archiveVersions[key] = (archiveVersions[key] ?: 0L) + 1L
    }

    
    @Synchronized
    override fun epoch(conversationId: String): Long = readEpoch(conversationId)

    private fun epochFile(id: String) = File(dir, "${safe(id)}.epoch")

    internal fun readEpoch(conversationId: String): Long = ConversationMetadata.readLong(epochFile(conversationId)) ?: 0L

    
    private fun writeEpoch(conversationId: String, value: Long): Boolean {
        dir.mkdirs()
        return runCatching {
            AtomicFiles.write(epochFile(conversationId), value.toString(), durable = true, move = AtomicFiles.Move.Atomic)
        }.getOrDefault(false)
    }

    
    @Synchronized
    fun delete(conversationId: String) {
        if (!writeEpoch(conversationId, readEpoch(conversationId) + 1)) {
            throw IOException("Cannot persist conversation epoch")
        }
        bumpArchiveVersion(conversationId)
        val main = file(conversationId).name
        val metadata = setOf(titleFile(conversationId).name, pinFile(conversationId).name,
            pageFile(conversationId).name, branchFile(conversationId).name, branchFile(conversationId).name + ".tmp", archiveFile(conversationId).name,
            restoreFile(conversationId).name, personaFile(conversationId).name, personaFile(conversationId).name + ".tmp",
            projectFile(conversationId).name, projectFile(conversationId).name + ".tmp", deskParentFile(conversationId).name,
            settingsFile(conversationId).name, settingsFile(conversationId).name + ".tmp")
        val files = dir.listFiles { f -> f.name == main || f.name.startsWith("$main.") || f.name in metadata }
            ?: if (Files.notExists(dir.toPath())) emptyArray() else throw IOException("Cannot list conversation files")
        files.firstOrNull { Files.isDirectory(it.toPath(), LinkOption.NOFOLLOW_LINKS) }?.let { throw IOException("Unexpected conversation directory: ${it.name}") }
        // Leave the history in place if any of its companion files cannot be removed. Whose work it is goes last, so it never stays without an owner.
        val owner = deskParentFile(conversationId).name
        files.sortedBy { when (it.name) { owner -> 2; main -> 1; else -> 0 } }.forEach { Files.deleteIfExists(it.toPath()) }
        usageRevision.value++
        deleted += safe(conversationId)
        liveDeskParents.remove(safe(conversationId))
        pendingSettings.remove(safe(conversationId))
        messageTimes.remove(main)
        touchedWhileLoading?.add(safe(conversationId))
        metas?.remove(safe(conversationId))
        if (_current.value == CurrentChat.Open(safe(conversationId))) setCurrent(null)
        _changes.tryEmit(conversationId)
        _deletions.tryEmit(conversationId)
    }

    
    @Synchronized
    fun setTitle(conversationId: String, title: String): Boolean {
        if (title(conversationId) != null) return false
        val ok = writeTitle(conversationId, title)
        if (ok) runCatching { autoTitleFile(conversationId).writeText("") }
        return ok
    }

    
    @Synchronized
    fun rename(conversationId: String, title: String): Boolean {
        val ok = writeTitle(conversationId, title)
        if (ok) autoTitleFile(conversationId).delete()
        return ok
    }

    
    @Synchronized
    fun titleByModel(conversationId: String): Boolean = autoTitleFile(conversationId).isFile

    internal fun writeTitle(conversationId: String, title: String): Boolean = writeTitleImpl(conversationId, title)

    @Synchronized
    fun pinnedAt(conversationId: String): Long? = ConversationMetadata.readLong(pinFile(conversationId))

    @Synchronized
    fun setPinned(conversationId: String, pinned: Boolean, at: Long = System.currentTimeMillis()): Boolean =
        setPinnedImpl(conversationId, pinned, at)

    @Synchronized
    fun archivedAt(conversationId: String): Long? = ConversationMetadata.readLong(archiveFile(conversationId))

    @Synchronized
    fun restoredAt(conversationId: String): Long? = ConversationMetadata.readLong(restoreFile(conversationId))

    @Synchronized
    fun setArchived(conversationId: String, archived: Boolean, at: Long = System.currentTimeMillis()): Boolean =
        setArchivedImpl(conversationId, archived, at)

    
    private fun lastMessageAt(f: File): Long? {
        val records = read(f)?.takeIf { it.isNotEmpty() } ?: return null
        return records.maxOf { it.first.atMs ?: f.lastModified() }
    }

    
    @Synchronized
    fun pageOrigin(conversationId: String): PageOrigin? = ConversationMetadata.readPageOrigin(pageFile(conversationId))

    @Synchronized
    fun setPageOrigin(conversationId: String, origin: PageOrigin): Boolean {
        if (safe(conversationId) in deleted) return false
        dir.mkdirs()
        val ok = ConversationMetadata.writePageOrigin(pageFile(conversationId), origin)
        touch(conversationId) { it.copy(page = pageOrigin(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    @Synchronized
    fun persona(conversationId: String): PersonaBinding? = ConversationMetadata.readPersona(personaFile(conversationId))

    @Synchronized
    fun setPersona(conversationId: String, personaId: String?, at: Long = System.currentTimeMillis()): Boolean {
        if (safe(conversationId) in deleted) return false
        val f = personaFile(conversationId)
        if (personaId == null) {
            val ok = !f.exists() || f.delete()
            if (ok) _changes.tryEmit(conversationId)
            return ok
        }
        if (!PersonaStore.isValidId(personaId)) return false
        val previous = persona(conversationId)
        dir.mkdirs()
        val ok = ConversationMetadata.writePersona(f, personaId, previous, at)
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    
    @Synchronized
    override fun deskParent(id: String): String? = ConversationMetadata.readText(deskParentFile(id))?.let(::safe)?.takeIf(String::isNotEmpty)

    
    fun deskChildren(parent: String): List<String> {
        val p = safe(parent).ifEmpty { return emptyList() }
        ensureIndex()
        return synchronized(this) {
            metas!!.filter { (id, m) -> m.deskParent == p && m.saved && id !in deleted }.keys.sorted()
        }
    }

    
    private val liveDeskParents = mutableSetOf<String>()

    
    @Synchronized
    fun setDeskParent(child: String, parent: String) {
        if (safe(child) in deleted || safe(parent).isEmpty()) return
        dir.mkdirs()
        liveDeskParents += safe(parent)
        val ok = runCatching { deskParentFile(child).writeText(safe(parent)) }.isSuccess
        touch(child) { it.copy(deskParent = deskParent(child)) }
        if (ok) _changes.tryEmit(child)
    }

    
    fun shownConversation(id: String): String = availableDeskParent(id) ?: id

    
    @Synchronized
    fun availableDeskParent(id: String): String? =
        deskParent(id)?.takeIf { parent -> isDeskParentAvailable(parent) { exists(parent) } }

    private inline fun isDeskParentAvailable(parent: String, saved: () -> Boolean): Boolean =
        parent !in deleted && (parent in liveDeskParents || saved())

    
    @Synchronized
    fun projectId(conversationId: String): String? = ConversationMetadata.readText(projectFile(conversationId))?.takeIf(ProjectStore::isValidId)

    
    fun projectConversationIds(projectId: String, active: List<String>): List<String> {
        ensureIndex()
        return synchronized(this) {
            val saved = metas!!.filter { (id, meta) -> meta.saved && meta.projectId == projectId && id !in deleted }.keys
            (saved + active.filter { projectId(it) == projectId }).toList()
        }
    }

    
    @Synchronized
    fun setProject(conversationId: String, projectId: String?): Boolean {
        if (safe(conversationId) in deleted) return false
        val f = projectFile(conversationId)
        if (projectId == null) {
            val existed = f.exists()
            val ok = !existed || f.delete()
            touch(conversationId) { it.copy(projectId = projectId(conversationId)) }
            if (existed && ok) _changes.tryEmit(conversationId)
            return ok
        }
        if (!ProjectStore.isValidId(projectId)) return false
        dir.mkdirs()
        val ok = runCatching {
            AtomicFiles.write(f, projectId, durable = true, move = AtomicFiles.Move.AtomicThenRename, fallback = AtomicFiles.Fallback.WriteDirect)
        }.isSuccess
        touch(conversationId) { it.copy(projectId = projectId(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    
    private val pendingSettings = mutableMapOf<String?, ConversationSettings>()

    @Synchronized fun hasPendingMainChoice(id: String?): Boolean = pendingSettings.containsKey(id)

    @Synchronized fun pendingMainChoice(id: String?): ModelChoice? = pendingSettings[id]?.main

    
    @Synchronized fun pendingSettings(id: String?): ConversationSettings? = pendingSettings[id]

    @Synchronized fun setPendingSettings(id: String?, settings: ConversationSettings) {
        pendingSettings[id] = settings
    }

    @Synchronized internal fun setPendingMainChoice(id: String?, choice: ModelChoice?) {
        pendingSettings[id] = (pendingSettings[id] ?: ConversationSettings()).copy(main = choice)
    }

    @Synchronized fun clearPendingMainChoice(id: String?) {
        pendingSettings.remove(id)
    }

    @Synchronized fun movePendingMainChoice(from: String?, to: String?) {
        val settings = pendingSettings.remove(from) ?: return
        pendingSettings[to] = settings
    }

    
    fun referencedModelConfigIds(): Set<String> {
        ensureIndex()
        return synchronized(this) {
            val saved = metas!!.values.mapNotNull { it.mainConfigId }
            val pending = pendingSettings.values.mapNotNull { (it.main as? ModelChoice.Model)?.configId }
            (saved + pending).toSet()
        }
    }

    
    fun runMainChoice(conversationId: String): ModelChoice? {
        settings(conversationId).main?.let { return it }
        val parent = deskParent(conversationId)?.takeIf { it != safe(conversationId) } ?: return null
        return if (hasPendingMainChoice(parent)) pendingMainChoice(parent) else settings(parent).main
    }

    
    fun runReasoningEffort(conversationId: String): String? {
        (pendingSettings(conversationId) ?: settings(conversationId)).effort?.let { return it }
        val parent = deskParent(conversationId)?.takeIf { it != safe(conversationId) } ?: return null
        return (pendingSettings(parent) ?: settings(parent)).effort
    }

    
    @Synchronized
    fun settings(conversationId: String): ConversationSettings = ConversationMetadata.readSettings(settingsFile(conversationId))

    @Synchronized
    fun setSettings(conversationId: String, settings: ConversationSettings): Boolean {
        if (safe(conversationId) in deleted) return false
        val ok = ConversationMetadata.writeSettings(settingsFile(conversationId), settings) { dir.mkdirs() }
        touch(conversationId) { it.copy(mainConfigId = mainConfigId(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    
    @Synchronized
    fun branch(
        sourceId: String,
        targetId: String,
        throughTurn: Int,
        title: String? = null,
        origin: BranchOrigin? = null,
    ): Boolean = copyBranch(sourceId, targetId, throughTurn, includeTurn = true, title, origin)

    
    @Synchronized
    fun branchBefore(
        sourceId: String,
        targetId: String,
        beforeTurn: Int,
        title: String? = null,
        origin: BranchOrigin? = null,
    ): Boolean = copyBranch(sourceId, targetId, beforeTurn, includeTurn = false, title, origin)

    
    private fun copyBranch(sourceId: String, targetId: String, turn: Int, includeTurn: Boolean, title: String?, origin: BranchOrigin?): Boolean =
        copyBranchImpl(sourceId, targetId, turn, includeTurn, title, origin)

    @Synchronized
    fun branchOrigin(conversationId: String): BranchOrigin? = ConversationMetadata.readBranchOrigin(branchFile(conversationId))

    @Synchronized
    override fun turns(conversationId: String): List<Turn> =
        com.shlok.ezer.diag.traceSection("Ezer:ConversationStore.turns") { records(conversationId).map { it.first } }

    internal fun callsFile(id: String) = File(dir, "${file(id).name}.calls")

    fun calls(conversationId: String): List<ConversationCall> = ConversationMetadata.readCalls(callsFile(conversationId))

    @Synchronized
    fun recordCall(conversationId: String, call: ConversationCall) = recordCallImpl(conversationId, call)

    
    fun observeCalls(conversationId: String): Flow<List<ConversationCall>> =
        changes.filter { it == conversationId }.map { calls(conversationId) }
            .onStart { emit(calls(conversationId)) }.distinctUntilChanged().flowOn(Dispatchers.IO)

    
    @Synchronized
    fun exists(conversationId: String): Boolean = file(conversationId).isFile

    
    @Synchronized
    fun records(conversationId: String): List<Pair<Turn, List<SharedFile>>> {
        val f = file(conversationId)
        if (!f.isFile) return emptyList()
        return read(f).orEmpty()
    }

    internal data class RecordsSnapshot(
        val conversations: List<Pair<String, List<Pair<Turn, List<SharedFile>>>>>,
        val hasReadFailures: Boolean,
    )

    @Synchronized
    internal fun allRecords(): RecordsSnapshot = allRecordsImpl(SETTINGS_SUFFIX)

    internal fun read(f: File): List<Pair<Turn, List<SharedFile>>>? = try {
        ConversationCodec.decode(readConversation(f))
    } catch (e: SerializationException) {
        null
    }

    @Synchronized
    fun import(conversationId: String, turns: List<Turn>): Boolean {
        if (file(conversationId).isFile || turns.isEmpty()) return false
        deleted -= safe(conversationId)
        write(conversationId, turns.map { it to emptyList() })
        return true
    }

    @Synchronized
    override fun append(conversationId: String, turn: Turn, runEpoch: Long?): Boolean =
        append(conversationId, turn, emptyList(), runEpoch)

    @Synchronized
    fun append(conversationId: String, turn: Turn, files: List<SharedFile> = emptyList(), runEpoch: Long? = null): Boolean =
        appendImpl(conversationId, turn, files, runEpoch)

    internal val pendingEditMetadata = java.util.concurrent.ConcurrentHashMap<String, Pair<String, List<String>>>()

    fun carryEditHistory(conversationId: String, expectedUserText: String, history: List<String>) {
        if (history.isEmpty()) pendingEditMetadata.remove(conversationId)
        else pendingEditMetadata[conversationId] = expectedUserText to history.takeLast(MAX_EDIT_HISTORY)
    }

    @Synchronized
    override fun updateTurn(conversationId: String, runId: String, transform: (Turn) -> Turn) {
        val f = file(conversationId)
        if (!f.isFile) return
        val records = read(f) ?: return
        if (records.none { it.first.runId == runId }) return
        write(conversationId, records.map { (t, fs) -> (if (t.runId == runId) transform(t) else t) to fs })
    }

    /** In-place edit of a sent user message at [turnIndex]; keeps reply and later turns intact. */
    @Synchronized
    fun editTurnUserText(conversationId: String, turnIndex: Int, newUserText: String): Boolean {
        if (safe(conversationId) in deleted) return false
        if (newUserText.isBlank()) return false
        val f = file(conversationId)
        if (!f.isFile) return false
        val records = read(f) ?: return false
        if (turnIndex !in records.indices) return false
        if (records[turnIndex].first.userText == newUserText) return true
        write(conversationId, ConversationRecords.editUserText(records, turnIndex, newUserText, MAX_EDIT_HISTORY))
        return true
    }

    /** Drops [fromTurn] and all later turns. [next] takes their place in the same write, so a message is never missing from the disk. */
    @Synchronized
    fun truncateFrom(conversationId: String, fromTurn: Int, next: Turn? = null): Boolean {
        if (safe(conversationId) in deleted) return false
        val f = file(conversationId)
        if (!f.isFile) return false
        val records = read(f) ?: return false
        if (fromTurn !in records.indices) return false
        write(conversationId, records.take(fromTurn) + listOfNotNull(next?.let { it to emptyList() }))
        return true
    }

    fun stripMemory(ids: Set<String>?) = stripMemoryImpl(ids)

    internal fun write(conversationId: String, all: List<Pair<Turn, List<SharedFile>>>) = writeImpl(conversationId, all)

    interface Owner {
        val conversations: ConversationStore
    }

    companion object {
        const val MAX_EDIT_HISTORY = 10

        fun shared(context: Context): ConversationStore = (context.applicationContext as? Owner)?.conversations
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement ConversationStore.Owner")

        private const val CURRENT_FRESH = "fresh"
        private const val SETTINGS_SUFFIX = ".settings.json"
        private const val DESK_PARENT_SUFFIX = ".desk_parent"
    }

    internal fun file(id: String) = File(dir, "${safe(id)}.json")
    internal fun titleFile(id: String) = File(dir, "${safe(id)}.title")
    private fun autoTitleFile(id: String) = File(dir, "${safe(id)}.json.title_auto")
    internal fun pinFile(id: String) = File(dir, "${safe(id)}.pin")
    private fun pageFile(id: String) = File(dir, "${safe(id)}.page")
    internal fun branchFile(id: String) = File(dir, "${safe(id)}.branch")
    internal fun archiveFile(id: String) = File(dir, "${safe(id)}.archive")
    internal fun restoreFile(id: String) = File(dir, "${safe(id)}.restored")
    private fun personaFile(id: String) = File(dir, "${safe(id)}.persona")
    private fun projectFile(id: String) = File(dir, "${safe(id)}.project")
    private fun deskParentFile(id: String) = File(dir, "${safe(id)}$DESK_PARENT_SUFFIX")
    private fun settingsFile(id: String) = File(dir, "${safe(id)}$SETTINGS_SUFFIX")

    private fun currentFile() = File(dir, "current")
    internal fun safe(id: String) = id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
}
