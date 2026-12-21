package com.shlok.ezer.chat

import com.shlok.ezer.cap.sandbox.SharedFile
import com.shlok.ezer.contracts.ConversationAccess
import android.content.Context
import com.shlok.ezer.core.agent.NoticeTurn
import com.shlok.ezer.core.run.record.RunMetricsStore
import com.shlok.ezer.core.model.usage.ConversationMeter
import com.shlok.ezer.core.model.usage.ConversationUsage
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.workspace.AtomicFiles
import com.shlok.ezer.settings.ModelChoice
import com.shlok.ezer.settings.PersonaStore
import com.shlok.ezer.core.agent.GeneratedAudio
import com.shlok.ezer.core.agent.GeneratedPhoto
import com.shlok.ezer.core.learn.memory.MemoryNote
import com.shlok.ezer.core.learn.memory.NoteKind
import com.shlok.ezer.core.learn.skills.SkillNote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.UUID

class ConversationStore(
    private val dir: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val readConversation: (File) -> String = { it.readText() },
) : ConversationAccess {
    constructor(context: Context) : this(File(context.filesDir, "conversations"))

    override fun newConversation(): String = UUID.randomUUID().toString()

    // Separate invalidation: model requests must not reload the transcript, reorder chats or reset auto-archive.
    private val usageRevision = MutableStateFlow(0L)
    private val metrics = RunMetricsStore(File(dir.parentFile, RunMetricsStore.FILE_NAME))
    private val usageJson = Json { ignoreUnknownKeys = true }

    fun observeUsage(id: String): Flow<ConversationUsage> =
        usageRevision.map { usageSnapshot(id) }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun meter(id: String) = ConversationMeter { change -> updateUsage(id, change) }

    private fun usageFile(id: String) = File(dir, "${file(id).name}.usage")

    @Synchronized
    internal fun usageSnapshot(id: String): ConversationUsage {
        val saved = usageFile(id)
        if (saved.isFile) return usageJson.decodeFromString(ConversationUsage.serializer(), saved.readText())
        val branch = branchOrigin(id)
        val inherited = branch?.let { it.parentTurn + if (it.afterTurn) 1 else 0 } ?: 0
        val history = turns(id).drop(inherited).filterNot(NoticeTurn::isNotice)
        if (history.isEmpty()) return ConversationUsage()
        val summaries = metrics.byIds(history.mapNotNull { it.runId }.toSet()).values
        // Historical summaries lack cache-report coverage and may omit calls made after a task ended.
        return ConversationUsage(input = summaries.sumOf { it.allInputTokens ?: it.inputTokens },
            output = summaries.sumOf { it.allOutputTokens ?: it.outputTokens }, partial = true)
    }

    @Synchronized
    private fun updateUsage(id: String, change: (ConversationUsage) -> ConversationUsage) {
        var changed = applyUsageUpdate(id, change)
        availableDeskParent(id)?.takeIf { it != safe(id) }?.let { parent ->
            if (applyUsageUpdate(parent, change)) changed = true
        }
        if (changed) usageRevision.value++
    }

    private fun applyUsageUpdate(id: String, change: (ConversationUsage) -> ConversationUsage): Boolean {
        if (safe(id) in deleted) return false
        val old = usageSnapshot(id)
        val next = change(old)
        if (old == next) return false
        dir.mkdirs()
        AtomicFiles.write(usageFile(id), usageJson.encodeToString(ConversationUsage.serializer(), next), durable = false)
        return true
    }

    private val _changes = MutableSharedFlow<String>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    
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

    
    private data class Meta(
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

    
    private var metas: MutableMap<String, Meta>? = null
    
    private var touchedWhileLoading: MutableSet<String>? = null

    private fun Meta.withRecords(records: List<Pair<Turn, List<SharedFile>>>?, modified: Long) = copy(
        saved = true, bodyKnown = true, first = records?.firstOrNull()?.first?.userText, firstVia = records?.firstOrNull()?.first?.via,
        turnCount = records?.size ?: 0, updatedAt = modified,
        memoryIds = records.orEmpty().flatMapTo(mutableSetOf()) { (t, _) -> t.memoryNotes.map { it.memoryId } + t.usedMemory },
    )

    private fun mainConfigId(id: String) = (settings(id).main as? ModelChoice.Model)?.configId

    
    private fun withBody(id: String, m: Meta): Meta {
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

    
    private fun ensureIndex() {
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

    
    private fun touch(id: String, change: (Meta) -> Meta) {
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
    override fun title(conversationId: String): String? =
        runCatching { titleFile(conversationId).takeIf { it.isFile }?.readText()?.trim() }.getOrNull()?.takeIf(String::isNotEmpty)

    
    private val deleted = mutableSetOf<String>()
    private val archiveVersions = mutableMapOf<String, Long>()
    private data class MessageTime(val modified: Long, val size: Long, val time: Long?)
    private val messageTimes = mutableMapOf<String, MessageTime>()
    private fun bumpArchiveVersion(id: String) {
        val key = safe(id)
        archiveVersions[key] = (archiveVersions[key] ?: 0L) + 1L
    }

    
    @Synchronized
    override fun epoch(conversationId: String): Long = readEpoch(conversationId)

    private fun epochFile(id: String) = File(dir, "${safe(id)}.epoch")

    private fun readEpoch(conversationId: String): Long =
        runCatching { epochFile(conversationId).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() }.getOrNull() ?: 0L

    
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
        // Leave the history in place if any of its companion files cannot be removed.
        files.sortedBy { it.name == main }.forEach { file ->
            val path = file.toPath()
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) throw IOException("Unexpected conversation directory: ${file.name}")
            Files.deleteIfExists(path)
        }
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

    private fun writeTitle(conversationId: String, title: String): Boolean {
        val t = title.trim()
        if (t.isEmpty() || safe(conversationId) in deleted) return false
        dir.mkdirs()
        val ok = runCatching { titleFile(conversationId).writeText(t) }.isSuccess
        touch(conversationId) { it.copy(title = title(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    
    @Synchronized
    fun pinnedAt(conversationId: String): Long? =
        runCatching { pinFile(conversationId).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() }.getOrNull()

    
    @Synchronized
    fun setPinned(conversationId: String, pinned: Boolean, at: Long = System.currentTimeMillis()): Boolean {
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

    
    @Synchronized
    fun archivedAt(conversationId: String): Long? =
        runCatching { archiveFile(conversationId).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() }.getOrNull()

    
    @Synchronized
    fun restoredAt(conversationId: String): Long? =
        runCatching { restoreFile(conversationId).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() }.getOrNull()

    
    @Synchronized
    fun setArchived(conversationId: String, archived: Boolean, at: Long = System.currentTimeMillis()): Boolean {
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

    
    private fun lastMessageAt(f: File): Long? {
        val records = read(f)?.takeIf { it.isNotEmpty() } ?: return null
        return records.maxOf { it.first.atMs ?: f.lastModified() }
    }

    
    @Synchronized
    fun pageOrigin(conversationId: String): PageOrigin? = runCatching {
        val f = pageFile(conversationId).takeIf { it.isFile } ?: return@runCatching null
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching null
        PageOrigin(str(o, "url") ?: return@runCatching null, str(o, "host") ?: return@runCatching null, str(o, "title").orEmpty())
    }.getOrNull()

    
    @Synchronized
    fun setPageOrigin(conversationId: String, origin: PageOrigin): Boolean {
        if (safe(conversationId) in deleted) return false
        dir.mkdirs()
        val json = buildJsonObject { put("url", origin.url); put("host", origin.host); put("title", origin.title) }
        val ok = runCatching { pageFile(conversationId).writeText(json.toString()) }.isSuccess
        touch(conversationId) { it.copy(page = pageOrigin(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    
    @Synchronized
    fun persona(conversationId: String): PersonaBinding? = runCatching {
        val f = personaFile(conversationId).takeIf { it.isFile } ?: return@runCatching null
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching null
        val current = str(o, "current")?.takeIf(PersonaStore::isValidId) ?: return@runCatching null
        val history = objects(o, "history").mapNotNull { h ->
            val to = str(h, "to")?.takeIf(PersonaStore::isValidId) ?: return@mapNotNull null
            val at = (h["at"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: return@mapNotNull null
            PersonaSwitch(at, str(h, "from")?.takeIf(PersonaStore::isValidId), to)
        }
        PersonaBinding(current, history.takeLast(MAX_PERSONA_HISTORY))
    }.getOrNull()

    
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
        val history = buildList {
            addAll(previous?.history.orEmpty())
            previous?.personaId?.takeIf { it != personaId }?.let { add(PersonaSwitch(at, it, personaId)) }
        }.takeLast(MAX_PERSONA_HISTORY)
        val json = buildJsonObject {
            put("version", 1)
            put("current", personaId)
            put("history", buildJsonArray {
                history.forEach { h ->
                    add(buildJsonObject {
                        put("at", h.at)
                        h.from?.let { put("from", it) }
                        put("to", h.to)
                    })
                }
            })
        }
        dir.mkdirs()
        val ok = runCatching {
            AtomicFiles.write(f, json.toString(), durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
        }.isSuccess
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    
    @Synchronized
    override fun deskParent(id: String): String? =
        runCatching { deskParentFile(id).takeIf { it.isFile }?.readText()?.trim() }.getOrNull()?.let(::safe)?.takeIf(String::isNotEmpty)

    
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
    internal fun availableDeskParent(id: String): String? =
        deskParent(id)?.takeIf { parent -> isDeskParentAvailable(parent) { exists(parent) } }

    private inline fun isDeskParentAvailable(parent: String, saved: () -> Boolean): Boolean =
        parent !in deleted && (parent in liveDeskParents || saved())

    
    @Synchronized
    fun projectId(conversationId: String): String? =
        runCatching { projectFile(conversationId).takeIf { it.isFile }?.readText()?.trim() }
            .getOrNull()?.takeIf(ProjectStore::isValidId)

    
    internal fun projectConversationIds(projectId: String, active: List<String>): List<String> {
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
            AtomicFiles.write(f, projectId, durable = false, move = AtomicFiles.Move.AtomicThenRename, fallback = AtomicFiles.Fallback.WriteDirect)
        }.isSuccess
        touch(conversationId) { it.copy(projectId = projectId(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    
    private val pendingSettings = mutableMapOf<String?, ConversationSettings>()

    @Synchronized internal fun hasPendingMainChoice(id: String?): Boolean = pendingSettings.containsKey(id)

    @Synchronized internal fun pendingMainChoice(id: String?): ModelChoice? = pendingSettings[id]?.main

    
    @Synchronized internal fun pendingSettings(id: String?): ConversationSettings? = pendingSettings[id]

    @Synchronized internal fun setPendingSettings(id: String?, settings: ConversationSettings) {
        pendingSettings[id] = settings
    }

    @Synchronized internal fun setPendingMainChoice(id: String?, choice: ModelChoice?) {
        pendingSettings[id] = (pendingSettings[id] ?: ConversationSettings()).copy(main = choice)
    }

    @Synchronized internal fun clearPendingMainChoice(id: String?) {
        pendingSettings.remove(id)
    }

    @Synchronized internal fun movePendingMainChoice(from: String?, to: String?) {
        val settings = pendingSettings.remove(from) ?: return
        pendingSettings[to] = settings
    }

    
    internal fun referencedModelConfigIds(): Set<String> {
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
    fun settings(conversationId: String): ConversationSettings = runCatching {
        val f = settingsFile(conversationId).takeIf { it.isFile } ?: return@runCatching ConversationSettings()
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching ConversationSettings()
        val main = (o["main"] as? JsonObject)?.let { choice ->
            val id = str(choice, "id")?.takeIf(String::isNotEmpty) ?: return@let null
            when (str(choice, "kind")) {
                "model" -> ModelChoice.Model(id)
                "group" -> ModelChoice.Group(id)
                else -> null
            }
        }
        ConversationSettings(main, str(o, "effort")?.takeIf(String::isNotEmpty))
    }.getOrDefault(ConversationSettings())

    
    @Synchronized
    fun setSettings(conversationId: String, settings: ConversationSettings): Boolean {
        if (safe(conversationId) in deleted) return false
        val f = settingsFile(conversationId)
        val ok = runCatching {
            if (settings == ConversationSettings()) {
                !f.exists() || Files.deleteIfExists(f.toPath()).let { true }
            } else {
                dir.mkdirs()
                val json = buildJsonObject {
                    settings.main?.let { choice ->
                        put("main", buildJsonObject {
                            put("kind", if (choice is ModelChoice.Model) "model" else "group")
                            put("id", when (choice) {
                                is ModelChoice.Model -> choice.configId
                                is ModelChoice.Group -> choice.groupId
                            })
                        })
                    }
                    settings.effort?.let { put("effort", it) }
                }
                AtomicFiles.write(f, json.toString(), durable = false)
                true
            }
        }.getOrDefault(false)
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

    
    private fun copyBranch(sourceId: String, targetId: String, turn: Int, includeTurn: Boolean, title: String?, origin: BranchOrigin?): Boolean {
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
        origin?.let { writeBranchOrigin(targetId, it) }
        return true
    }

    
    @Synchronized
    fun branchOrigin(conversationId: String): BranchOrigin? = runCatching {
        val f = branchFile(conversationId).takeIf { it.isFile } ?: return@runCatching null
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching null
        val parentId = str(o, "parent")?.takeIf(String::isNotEmpty) ?: return@runCatching null
        val parentTurn = (o["turn"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()?.takeIf { it >= 0 } ?: return@runCatching null
        val afterTurn = (o["after"] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: return@runCatching null
        val at = (o["at"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: return@runCatching null
        BranchOrigin(parentId, parentTurn, afterTurn, at)
    }.getOrNull()

    
    private fun writeBranchOrigin(conversationId: String, origin: BranchOrigin) {
        dir.mkdirs()
        val json = buildJsonObject {
            put("parent", origin.parentId); put("turn", origin.parentTurn); put("after", origin.afterTurn); put("at", origin.at)
        }
        runCatching {
            AtomicFiles.write(branchFile(conversationId), json.toString(), durable = false,
                move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
        }
        touch(conversationId) { it.copy(branch = branchOrigin(conversationId)) }
    }

    
    @Synchronized
    override fun turns(conversationId: String): List<Turn> =
        com.shlok.ezer.diag.traceSection("Ezer:ConversationStore.turns") { records(conversationId).map { it.first } }

    private fun callsFile(id: String) = File(dir, "${file(id).name}.calls")
    private val callsJson = Json { ignoreUnknownKeys = true }

    
    fun calls(conversationId: String): List<ConversationCall> = runCatching {
        val f = callsFile(conversationId).takeIf { it.isFile } ?: return@runCatching emptyList()
        callsJson.decodeFromString(ListSerializer(ConversationCall.serializer()), f.readText())
    }.getOrDefault(emptyList())

    
    @Synchronized
    fun recordCall(conversationId: String, call: ConversationCall) {
        if (safe(conversationId) in deleted) return
        val next = calls(conversationId).upsert(call)
        dir.mkdirs()
        val ok = runCatching {
            AtomicFiles.write(callsFile(conversationId), callsJson.encodeToString(ListSerializer(ConversationCall.serializer()), next), durable = false)
        }.isSuccess
        if (ok) _changes.tryEmit(conversationId)
    }

    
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
    internal fun allRecords(): RecordsSnapshot {
        val exists = runCatching { dir.exists() }.getOrElse { return RecordsSnapshot(emptyList(), true) }
        if (!exists) return RecordsSnapshot(emptyList(), false)
        val files = runCatching { dir.listFiles { f -> f.isFile && f.name.endsWith(".json") && !f.name.endsWith(SETTINGS_SUFFIX) } }.getOrNull()
            ?: return RecordsSnapshot(emptyList(), true)
        var failed = false
        val conversations = files.sortedBy { it.name }.mapNotNull { f ->
            val records = runCatching { read(f) }.getOrNull()
            if (records == null) {
                failed = true
                null
            } else f.nameWithoutExtension to records
        }
        return RecordsSnapshot(conversations, failed)
    }

    
    private fun read(f: File): List<Pair<Turn, List<SharedFile>>>? = try {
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

    fun append(conversationId: String, turn: Turn, files: List<SharedFile> = emptyList(), runEpoch: Long? = null): Boolean =
        com.shlok.ezer.diag.traceSection("Ezer:ConversationStore.append") {
            if (runEpoch != null && runEpoch != readEpoch(conversationId)) return@traceSection false
            bumpArchiveVersion(conversationId)
            deleted -= safe(conversationId)
            archiveFile(conversationId).delete()
            touch(conversationId) { it.copy(archivedAt = null) }
            val f = file(conversationId)
            val prior = if (f.isFile) read(f) else emptyList()
            if (prior == null) {
                AtomicFiles.quarantine(f, AtomicFiles.Quarantine.RenameCorrupt, dedupe = false)
            }
            val pendingEdit = pendingEditMetadata.remove(conversationId)
            val withEdit = if (pendingEdit != null && pendingEdit.first == turn.userText && pendingEdit.second.isNotEmpty()) {
                turn.copy(editHistory = pendingEdit.second.takeLast(MAX_EDIT_HISTORY))
            } else turn
            val stored = if (withEdit.atMs == null) withEdit.copy(atMs = clock()) else withEdit
            write(conversationId, insertByTime(prior.orEmpty(), stored to files))
            true
        }

    private val pendingEditMetadata = java.util.concurrent.ConcurrentHashMap<String, Pair<String, List<String>>>()

    
    fun carryEditHistory(conversationId: String, expectedUserText: String, history: List<String>) {
        if (history.isEmpty()) pendingEditMetadata.remove(conversationId)
        else pendingEditMetadata[conversationId] = expectedUserText to history.takeLast(MAX_EDIT_HISTORY)
    }

    
    private fun insertByTime(records: List<Pair<Turn, List<SharedFile>>>, record: Pair<Turn, List<SharedFile>>): List<Pair<Turn, List<SharedFile>>> {
        val at = record.first.atMs ?: return records + record
        val after = records.indexOfLast { (it.first.atMs ?: Long.MIN_VALUE) <= at }
        if (after == records.lastIndex) return records + record
        return records.take(after + 1) + record + records.drop(after + 1)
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
        val updated = records.toMutableList()
        updated[turnIndex] = updated[turnIndex].let { (t, fs) ->
            val history = (t.editHistory + t.userText).takeLast(MAX_EDIT_HISTORY)
            t.copy(userText = newUserText, edited = true, editHistory = history) to fs
        }
        write(conversationId, updated)
        return true
    }

    /** Truncate [conversationId] starting at [fromTurn] (inclusive), dropping that turn and all later turns. */
    @Synchronized
    fun truncateFrom(conversationId: String, fromTurn: Int): Boolean {
        if (safe(conversationId) in deleted) return false
        val f = file(conversationId)
        if (!f.isFile) return false
        val records = read(f) ?: return false
        if (fromTurn !in records.indices) return false
        write(conversationId, records.take(fromTurn))
        return true
    }

    
    fun stripMemory(ids: Set<String>?) {
        ensureIndex()
        synchronized(this) {
            val targets = metas!!.entries.map { it.key to it.value }.filter { (id, stat) ->
                val m = runCatching { withBody(id, stat) }.getOrDefault(stat)
                m.saved && (!m.bodyKnown || m.memoryIds.isNotEmpty()) && (ids == null || !m.bodyKnown || m.memoryIds.any { it in ids })
            }.map { it.first }
            targets.forEach { id ->
                val records = read(file(id)) ?: return@forEach
                fun keep(m: String) = ids != null && m !in ids
                val stripped = records.map { (t, fs) -> t.copy(memoryNotes = t.memoryNotes.filter { keep(it.memoryId) }, usedMemory = t.usedMemory.filter(::keep)) to fs }
                if (stripped != records) write(id, stripped)
            }
        }
    }

    private fun write(conversationId: String, all: List<Pair<Turn, List<SharedFile>>>) {
        bumpArchiveVersion(conversationId)
        messageTimes.remove(file(conversationId).name)
        dir.mkdirs()
        AtomicFiles.write(file(conversationId), ConversationCodec.encode(all), durable = false,
            move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
        touch(conversationId) { it.withRecords(all, file(conversationId).lastModified()) }
        _changes.tryEmit(conversationId)
    }

    private fun objects(o: JsonObject, k: String) = (o[k] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.contentOrNull

    interface Owner {
        val conversations: ConversationStore
    }

    companion object {
        const val MAX_EDIT_HISTORY = 10

        fun shared(context: Context): ConversationStore = (context.applicationContext as? Owner)?.conversations
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement ConversationStore.Owner")

        
        private const val CURRENT_FRESH = "fresh"

        
        private const val MAX_PERSONA_HISTORY = 50
        
        private const val SETTINGS_SUFFIX = ".settings.json"
        private const val DESK_PARENT_SUFFIX = ".desk_parent"
    }

    private fun file(id: String) = File(dir, "${safe(id)}.json")
    private fun titleFile(id: String) = File(dir, "${safe(id)}.title")
    
    private fun autoTitleFile(id: String) = File(dir, "${safe(id)}.json.title_auto")
    private fun pinFile(id: String) = File(dir, "${safe(id)}.pin")
    private fun pageFile(id: String) = File(dir, "${safe(id)}.page")
    private fun branchFile(id: String) = File(dir, "${safe(id)}.branch")
    private fun archiveFile(id: String) = File(dir, "${safe(id)}.archive")
    private fun restoreFile(id: String) = File(dir, "${safe(id)}.restored")
    private fun personaFile(id: String) = File(dir, "${safe(id)}.persona")
    private fun projectFile(id: String) = File(dir, "${safe(id)}.project")
    private fun deskParentFile(id: String) = File(dir, "${safe(id)}$DESK_PARENT_SUFFIX")
    private fun settingsFile(id: String) = File(dir, "${safe(id)}$SETTINGS_SUFFIX")

    
    private fun currentFile() = File(dir, "current")
    private fun safe(id: String) = id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
}

data class ConversationSummary(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val pinnedAt: Long? = null,
    val page: PageOrigin? = null,
    val branchOf: BranchOrigin? = null,
    val archivedAt: Long? = null,
    
    val restoredAt: Long? = null,
    
    val projectId: String? = null,
    
    val turnCount: Int = 0,
    
    val via: String? = null,
) {
    
    val origin: Origin? get() = via?.takeIf { it.isNotBlank() }?.let { Origin.Via(it) }
        ?: Origin.Computer.takeIf { com.shlok.ezer.core.remote.RemoteTaskService.isConversation(id) }

    sealed interface Origin {
        data class Via(val name: String) : Origin
        data object Computer : Origin
    }
}

data class PersonaBinding(val personaId: String, val history: List<PersonaSwitch> = emptyList())

data class PersonaSwitch(val at: Long, val from: String?, val to: String)

data class BranchOrigin(val parentId: String, val parentTurn: Int, val afterTurn: Boolean, val at: Long)

sealed interface CurrentChat {
    data object Fresh : CurrentChat

    data class Open(val id: String) : CurrentChat
}

data class PageOrigin(val url: String, val host: String, val title: String = "")
