package com.shlok.ezer.core.miniapp

import com.shlok.ezer.core.workspace.AtomicFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

@Serializable
enum class AppOrigin { Own, Imported, Directory }

@Serializable
data class FeedState(val enabled: Boolean = false, val apps: List<String> = emptyList(), val triggerId: String? = null)

@Serializable
data class Suggestion(val id: String, val text: String, val goal: String, val signal: String, val atMs: Long)

@Serializable
data class MiniAppEntry(
    val id: String,
    val name: String,
    val version: Int,
    val createdMs: Long,
    val updatedMs: Long,
    val usedMs: Long,
    val origin: AppOrigin,
    val conversationId: String? = null,
    val feeds: Map<String, FeedState> = emptyMap(),
    val suggestions: List<Suggestion> = emptyList(),
    val shortcut: Boolean = false,
    val drafted: Map<String, Long> = emptyMap(),
)

data class VersionInfo(val version: Int, val atMs: Long, val note: String)

sealed interface RollbackResult {
    data object Done : RollbackResult

    
    data class NeedsSnapshot(val atMs: Long, val newerRows: Int) : RollbackResult

    
    data object NoSnapshot : RollbackResult
}

class MiniAppStore(
    val root: File,
    private val opener: SqlOpener,
    
    val clock: () -> Long,
    private val random: Random = Random.Default,
) {
    
    var onChange: (String) -> Unit = {}

    private val lock = Any()
    private val dbs = HashMap<String, SqlDb>()
    private val readDbs = HashMap<String, SqlDb>()
    private val dataVersions = ConcurrentHashMap<String, Long>()

    
    @Volatile private var restoreGate: java.util.concurrent.CountDownLatch? = null

    fun list(): List<MiniAppEntry> = synchronized(lock) { loadIndex() }

    fun entry(id: String): MiniAppEntry? = if (!ID.matches(id)) null else list().firstOrNull { it.id == id }

    
    fun update(id: String, f: (MiniAppEntry) -> MiniAppEntry): Unit = synchronized(lock) {
        known(id)
        val all = loadIndex()
        val old = all.firstOrNull { it.id == id } ?: throw NoSuchElementException("no mini app $id")
        val new = f(old)
        require(new.id == id) { "update cannot change the id of $id" }
        val rebound = new.conversationId != null && new.conversationId != old.conversationId
        saveIndex(if (rebound) all.filter { it.id != id } + new else all.map { if (it.id == id) new else it })
    }

    
    fun boundTo(conversationId: String): String? = list().lastOrNull { it.conversationId == conversationId }?.id

    
    fun newId(name: String): String = synchronized(lock) {
        val slug = name.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.joinToString("-")
            .take(MAX_SLUG).trimEnd('-').ifEmpty { "app" }
        val taken = loadIndex().map { it.id }.toSet()
        generateSequence { "$slug-" + "%04x".format(random.nextInt(0x10000)) }
            .first { it !in taken && !root.resolve(it).exists() }
    }

    
    private fun distinctName(m: MiniAppManifest, self: String?): MiniAppManifest {
        fun key(n: String) = n.trim().lowercase()
        val taken = loadIndex().filter { it.id != self }.map { key(it.name) }.toSet()
        if (key(m.name) !in taken) return m
        val base = m.name.trim()
        val name = generateSequence(2) { it + 1 }.map { "$base ($it)" }.first { key(it) !in taken }
        return m.copy(name = name)
    }

    
    fun manifest(id: String, version: Int? = null): MiniAppManifest = synchronized(lock) {
        val n = version ?: currentVersion(known(id))
        val m = parseManifest(versionDir(known(id), n).resolve(APP_JSON).readText()).getOrThrow()
        val name = if (version == null) indexedName(id, n) else null
        if (name == null || name == m.name) m else m.copy(name = name)
    }

    private fun indexedName(id: String, version: Int): String? =
        loadIndex().firstOrNull { it.id == id && it.version == version }?.name

    
    fun files(id: String, version: Int? = null): Map<String, Long> {
        val dir = versionDir(known(id), version ?: currentVersion(id))
        return dir.walkTopDown().filter { it.isFile }
            .map { it.relativeTo(dir).invariantSeparatorsPath to it.length() }
            .filter { (path, _) -> path != APP_JSON && path != NOTE_JSON }
            .toMap(sortedMapOf())
    }

    
    fun read(id: String, path: String, version: Int? = null): ByteArray? {
        if (!ID.matches(id) || (pathIssue(path) != null && path != APP_JSON)) return null
        if (path == APP_JSON && version == null) return synchronized(lock) {
            val n = currentVersion(id)
            val raw = read(id, path, n) ?: return@synchronized null
            val name = indexedName(id, n) ?: return@synchronized raw
            val m = parseManifest(raw.decodeToString()).getOrNull() ?: return@synchronized raw
            if (m.name == name) raw
            else MiniAppJson.encodeToString(MiniAppManifest.serializer(), m.copy(name = name)).toByteArray()
        }
        val f = versionDir(id, version ?: currentVersion(id)).resolve(path)
        return if (f.isFile) f.readBytes() else null
    }

    
    fun uiDir(id: String): File = versionDir(known(id), currentVersion(id))

    
    fun versions(id: String): List<VersionInfo> = synchronized(lock) {
        versionNumbers(known(id)).map { n ->
            val note = JSON.decodeFromString(VersionNote.serializer(), versionDir(id, n).resolve(NOTE_JSON).readText())
            VersionInfo(n, note.atMs, note.note)
        }
    }

    
    fun create(
        requested: MiniAppManifest,
        files: Map<String, ByteArray>,
        origin: AppOrigin,
        conversationId: String?,
        note: String = "",
    ): MiniAppEntry {
        checkFiles(files)
        val entry = synchronized(lock) {
            val m = distinctName(requested, null)
            val id = newId(m.name)
            val now = clock()
            val dir = root.resolve(id)
            try {
                writeVersion(versionDir(id, 1), m, files, now, note)
                writeCurrent(id, 1)
                SchemaSql.init(db(id), m)
                MiniAppEntry(id, m.name, 1, now, now, now, origin, conversationId).also { saveIndex(loadIndex() + it) }
            } catch (e: Throwable) {
                closeDbs(id)
                dir.deleteRecursively()
                throw e
            }
        }
        return entry
    }

    
    fun commit(
        id: String,
        requested: MiniAppManifest,
        files: Map<String, ByteArray>,
        plan: SchemaPlan,
        note: String,
        zone: ZoneId = ZoneId.systemDefault(),
    ): MiniAppEntry {
        known(id)
        checkFiles(files)
        val entry = synchronized(lock) {
            val m = distinctName(requested, id)
            val index = loadIndex()
            val old = index.firstOrNull { it.id == id } ?: throw NoSuchElementException("no mini app $id")
            val oldVersion = currentVersion(id)
            val newVersion = (versionNumbers(id).maxOrNull() ?: 0) + 1
            val now = clock()
            val staging = versionsDir(id).resolve("$newVersion$TMP")
            val final = versionDir(id, newVersion)
            val snapshot = snapshotFile(id, oldVersion)
            val snapshotTmp = File(snapshot.path + TMP)
            val snapshotBak = File(snapshot.path + BAK)
            val updated = old.copy(name = m.name, version = newVersion, updatedMs = now)
            var migrated = false
            var snapshotMoved = false
            try {
                staging.deleteRecursively()
                writeVersion(staging, m, files, now, note)
                if (plan.steps.isNotEmpty()) takeSnapshot(id, snapshotTmp, now)
                SchemaDiff.apply(db(id), plan, zone)
                migrated = plan.steps.isNotEmpty()
                move(staging, final)
                if (plan.steps.isNotEmpty()) {
                    if (snapshot.exists()) move(snapshot, snapshotBak)
                    move(snapshotTmp, snapshot)
                    snapshotMoved = true
                }
                writeCurrent(id, newVersion)
                saveIndex(index.map { if (it.id == id) updated else it })
            } catch (e: Throwable) {
                runCatching {
                    if (migrated) restoreDb(id, if (snapshotMoved) snapshot else snapshotTmp)
                    if (snapshotMoved) {
                        snapshot.delete()
                        if (snapshotBak.exists()) move(snapshotBak, snapshot)
                    }
                    snapshotTmp.delete()
                    staging.deleteRecursively()
                    final.deleteRecursively()
                    writeCurrent(id, oldVersion)
                    saveIndex(index)
                }.exceptionOrNull()?.let(e::addSuppressed)
                throw e
            }
            snapshotBak.delete()
            pruneVersions(id, newVersion)
            pruneSnapshots(id)
            updated
        }
        bump(id)
        return entry
    }

    
    fun rollback(id: String, version: Int, useSnapshot: Boolean): RollbackResult {
        val result = synchronized(lock) {
            require(version in versionNumbers(known(id))) { "no version $version of $id" }
            val target = manifest(id, version)
            if (isSubset(id, target)) {
                pointTo(id, version, target)
                return@synchronized RollbackResult.Done
            }
            val (file, atMs) = findSnapshot(id, target) ?: return@synchronized RollbackResult.NoSnapshot
            if (!useSnapshot) return@synchronized RollbackResult.NeedsSnapshot(atMs, newerRows(id, atMs))
            restoreDb(id, file)
            pointTo(id, version, target)
            RollbackResult.Done
        }
        if (result == RollbackResult.Done) bump(id)
        return result
    }

    
    fun db(id: String): SqlDb = synchronized(lock) {
        known(id)
        awaitRestore()
        dbs.getOrPut(id) { opener.open(dbFile(id).also { it.parentFile.mkdirs() }, false) }
    }

    
    fun readDb(id: String): SqlDb = synchronized(lock) {
        db(id)
        readDbs.getOrPut(id) { opener.open(dbFile(id), true) }
    }

    
    fun engine(id: String, zone: ZoneId): ActionEngine = ActionEngine(db(known(id)), manifest(id), clock, zone) { bump(id) }

    
    internal fun runIfNoticeFeedCurrent(
        id: String,
        version: Int,
        feed: FeedDecl,
        state: FeedState,
        write: () -> ActionResult,
    ): ActionResult? = synchronized(lock) {
        awaitRestore()
        val current = entry(id)
        if (current?.version != version || !state.enabled || current.feeds[feed.id] != state ||
            feed.on.notification == null || feed !in manifest(id).feeds
        ) return@synchronized null
        write()
    }

    
    fun filesDir(id: String): File = dataDir(known(id)).resolve("files")

    
    fun dataVersion(id: String): Long = dataVersions[id] ?: 0L

    
    fun importData(id: String, source: File): Int {
        known(id)
        val n = synchronized(lock) { ImportedData.copy(source, db(id), manifest(id), opener) }
        bump(id)
        return n
    }

    
    fun closeAll(reopened: Boolean = false) {
        val ids = synchronized(lock) {
            (dbs.keys + readDbs.keys).toSet().forEach(::closeDbs)
            if (reopened) loadIndex().map { it.id } else emptyList()
        }
        ids.forEach(::bump)
    }

    
    fun beginRestore(): Unit = synchronized(lock) {
        restoreGate = java.util.concurrent.CountDownLatch(1)
        (dbs.keys + readDbs.keys).toSet().forEach(::closeDbs)
    }

    
    fun endRestore() {
        restoreGate?.countDown()
        restoreGate = null
        synchronized(lock) { loadIndex().map { it.id } }.forEach(::bump)
    }

    
    fun delete(id: String): Unit = synchronized(lock) {
        if (!ID.matches(id)) return
        closeDbs(id)
        root.resolve(id).deleteRecursively()
        val all = loadIndex()
        if (all.any { it.id == id }) saveIndex(all.filter { it.id != id })
    }

    
    private fun known(id: String): String = id.takeIf { ID.matches(it) } ?: throw NoSuchElementException("no mini app $id")

    private fun bump(id: String) {
        dataVersions.merge(id, 1L, Long::plus)
        onChange(id)
    }

    private fun versionsDir(id: String) = root.resolve(id).resolve("versions")
    private fun versionDir(id: String, n: Int) = versionsDir(id).resolve(n.toString())
    private fun dataDir(id: String) = root.resolve(id).resolve("data")
    private fun dbFile(id: String) = dataDir(id).resolve("app.db")
    private fun snapshotsDir(id: String) = dataDir(id).resolve("snapshots")
    private fun snapshotFile(id: String, n: Int) = snapshotsDir(id).resolve("$n.db")
    private fun indexFile() = root.resolve("index.json")

    private fun currentVersion(id: String): Int =
        root.resolve(id).resolve("current").readText().trim().toIntOrNull() ?: error("bad current version of $id")

    private fun writeCurrent(id: String, n: Int) {
        AtomicFiles.write(root.resolve(id).resolve("current"), n.toString(), durable = true)
    }

    
    private fun versionNumbers(id: String): List<Int> =
        versionsDir(id).list().orEmpty().mapNotNull { it.toIntOrNull() }.sorted()

    private fun writeVersion(dir: File, m: MiniAppManifest, files: Map<String, ByteArray>, atMs: Long, note: String) {
        dir.mkdirs()
        files.forEach { (path, bytes) -> dir.resolve(path).also { it.parentFile.mkdirs() }.writeBytes(bytes) }
        dir.resolve(APP_JSON).writeText(MiniAppJson.encodeToString(MiniAppManifest.serializer(), m))
        dir.resolve(NOTE_JSON).writeText(JSON.encodeToString(VersionNote.serializer(), VersionNote(atMs, note)))
    }

    
    private fun pointTo(id: String, version: Int, target: MiniAppManifest) {
        val name = distinctName(target, id).name
        val all = loadIndex()
        writeCurrent(id, version)
        saveIndex(all.map { if (it.id == id) it.copy(name = name, version = version, updatedMs = clock()) else it })
    }

    
    private fun pruneVersions(id: String, current: Int) {
        versionNumbers(id).dropLast(KEEP_VERSIONS).filter { it != current }.forEach { versionDir(id, it).deleteRecursively() }
    }

    
    private fun pruneSnapshots(id: String) {
        snapshots(id).sortedByDescending { it.second }.drop(KEEP_SNAPSHOTS).forEach { (f, _) -> (sidecars(f) + f).forEach(File::delete) }
    }

    
    private fun snapshots(id: String): List<Pair<File, Long>> =
        snapshotsDir(id).listFiles().orEmpty().filter { it.isFile && SNAPSHOT_NAME.matches(it.name) }.map { it to snapshotAt(it) }

    
    private fun takeSnapshot(id: String, target: File, now: Long) {
        target.parentFile.mkdirs()
        target.delete()
        db(id).vacuumInto(target)
        opener.open(target, false).use { snap ->
            snap.exec("INSERT OR REPLACE INTO _ezer_meta (key, value) VALUES (?, ?)", listOf(SNAPSHOT_AT, now.toString()))
            snap.exec("PRAGMA journal_mode=DELETE")
        }
        sidecars(target).forEach(File::delete)
    }

    private fun snapshotAt(file: File): Long = runCatching {
        opener.open(file, true).use { db ->
            (db.query("SELECT value FROM _ezer_meta WHERE key = ?", listOf(SNAPSHOT_AT)).rows.single().single() as String).toLong()
        }
    }.getOrElse { file.lastModified() }

    
    private fun restoreDb(id: String, source: File) {
        val high = BatchNumbers.high(db(id))
        closeDbs(id)
        val target = dbFile(id)
        // The data in use stays until the copy is complete, so dying halfway never leaves the mini app without data.
        val copy = File(target.parentFile, target.name + ".restoring")
        try {
            source.copyTo(copy, overwrite = true)
            sidecars(target).forEach(File::delete)
            Files.move(copy.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            copy.delete()
        }
        val db = db(id)
        db.tx {
            db.exec("DELETE FROM _ezer_meta WHERE key = ?", listOf(SNAPSHOT_AT))
            BatchNumbers.record(db, maxOf(high, BatchNumbers.high(db)))
        }
    }

    
    private fun awaitRestore() {
        val gate = restoreGate ?: return
        check(gate.await(RESTORE_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)) { "A backup restore is in progress, so the mini app database cannot be opened right now" }
    }

    private fun closeDbs(id: String) {
        listOfNotNull(readDbs.remove(id), dbs.remove(id)).forEach { runCatching { it.close() } }
    }

    private fun sidecars(db: File) = listOf(File(db.path + "-wal"), File(db.path + "-shm"), File(db.path + "-journal"))

    
    private fun isSubset(id: String, target: MiniAppManifest): Boolean {
        val current = manifest(id)
        val db = db(id)
        return target.tables.all { (table, decl) ->
            val physical = db.query("PRAGMA table_info(${SchemaSql.quote(table)})").let { r ->
                val name = r.columns.indexOf("name")
                val type = r.columns.indexOf("type")
                r.rows.associate { it[name] as String to it[type] as String }
            }
            physical.isNotEmpty() && decl.columns.all { (col, d) ->
                physical[col].equals(SchemaSql.sqlType(d.type), ignoreCase = true) &&
                    current.tables[table]?.columns?.get(col)?.let { it.type == d.type } ?: true
            }
        }
    }

    
    private fun findSnapshot(id: String, target: MiniAppManifest): Pair<File, Long>? =
        snapshots(id).filter { (file, _) ->
            val n = file.name.removeSuffix(".db").toInt()
            n in versionNumbers(id) && manifest(id, n).tables == target.tables
        }.maxByOrNull { it.second }

    
    private fun newerRows(id: String, atMs: Long): Int {
        val db = db(id)
        val tables = db.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE '\\_ezer\\_%' ESCAPE '\\'")
            .rows.map { it.single() as String }
        return tables.sumOf { t ->
            (db.query("SELECT count(*) FROM ${SchemaSql.quote(t)} WHERE _created > ? OR _updated > ?", listOf(atMs, atMs)).rows.single().single() as Long).toInt()
        }
    }

    private fun loadIndex(): List<MiniAppEntry> {
        val f = indexFile()
        if (!f.isFile) return emptyList()
        return runCatching { JSON.decodeFromString(Index.serializer(), f.readText()).apps }.getOrElse {
            AtomicFiles.quarantine(f, AtomicFiles.Quarantine.RenameCorrupt, clock())
            emptyList()
        }
    }

    private fun saveIndex(apps: List<MiniAppEntry>) {
        root.mkdirs()
        AtomicFiles.write(indexFile(), JSON.encodeToString(Index.serializer(), Index(apps)), durable = true)
    }

    private fun move(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    @Serializable
    private data class Index(val apps: List<MiniAppEntry> = emptyList())

    @Serializable
    private data class VersionNote(val atMs: Long, val note: String)

    companion object {
        const val KEEP_VERSIONS = 20
        const val KEEP_SNAPSHOTS = 3
        
        private const val RESTORE_WAIT_MS = 30_000L
        private const val APP_JSON = "app.json"
        private const val NOTE_JSON = "note.json"
        private const val TMP = ".tmp"
        private const val BAK = ".bak"
        private const val SNAPSHOT_AT = "snapshot_at"
        private const val MAX_SLUG = 32
        private val SNAPSHOT_NAME = Regex("^[0-9]+\\.db$")

        
        val ID = Regex("^[a-z0-9]+(-[a-z0-9]+)*-[0-9a-f]{4}$")
        private val PATH = Regex("^[a-zA-Z0-9_\\-./]+$")
        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        
        fun pathIssue(path: String): String? = when {
            !PATH.matches(path) -> "only letters, digits, _ - . / are allowed"
            path.startsWith("/") -> "must be relative"
            ".." in path -> "must not contain .."
            path.split('/').any { it.isEmpty() || it == "." } -> "empty or . segment"
            path == APP_JSON || path == NOTE_JSON -> "$path is reserved"
            else -> null
        }

        private fun checkFiles(files: Map<String, ByteArray>) {
            files.keys.forEach { p -> pathIssue(p)?.let { throw IllegalArgumentException("bad file path \"$p\": $it") } }
        }
    }
}
