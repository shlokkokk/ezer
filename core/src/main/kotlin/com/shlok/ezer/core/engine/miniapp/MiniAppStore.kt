package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.FeedState
import com.shlok.ezer.core.miniapp.MiniAppEntry
import com.shlok.ezer.core.miniapp.MiniAppJson
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.Rename
import com.shlok.ezer.core.miniapp.RollbackResult
import com.shlok.ezer.core.miniapp.SchemaPlan
import com.shlok.ezer.core.miniapp.SqlDb
import com.shlok.ezer.core.miniapp.SqlOpener
import com.shlok.ezer.core.miniapp.VersionInfo
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** Persistent filesystem and SQLite store for mini apps, versions, and snapshots. */
class MiniAppStore(
    val root: File,
    private val opener: SqlOpener,
    val clock: () -> Long,
    private val random: Random = Random.Default,
) {
    private val lock = Any()
    private val dbs = HashMap<String, SqlDb>()
    private val readDbs = HashMap<String, SqlDb>()
    private val dataVersions = ConcurrentHashMap<String, Long>()
    @Volatile private var restoreGate: CountDownLatch? = null

    private val indexJson = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val indexFile get() = File(root, "index.json")

    @Serializable
    private data class IndexDoc(val apps: List<MiniAppEntry> = emptyList())

    @Serializable
    private data class NoteDoc(val atMs: Long, val note: String)

    var onChange: (String) -> Unit = {}

    private fun notifyChanged(id: String) {
        val cb = synchronized(lock) { onChange }
        runCatching { cb(id) }
    }

    fun list(): List<MiniAppEntry> = synchronized(lock) { loadIndex() }

    fun entry(id: String): MiniAppEntry? = synchronized(lock) { loadIndex().firstOrNull { it.id == id } }

    fun update(id: String, transform: (MiniAppEntry) -> MiniAppEntry) {
        val changed = synchronized(lock) {
            val apps = loadIndex().toMutableList()
            val idx = apps.indexOfFirst { it.id == id }
            if (idx < 0) return
            apps[idx] = transform(apps[idx])
            saveIndex(apps)
            true
        }
        if (changed) notifyChanged(id)
    }

    /** Returns the id of the last app bound to [conversationId] in index.json. */
    fun boundTo(conversationId: String): String? = synchronized(lock) {
        loadIndex().lastOrNull { it.conversationId == conversationId }?.id
    }

    fun newId(name: String): String {
        val slug = name.lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(32)
            .trimEnd('-')
            .ifEmpty { "app" }
        val suffix = Integer.toHexString(random.nextInt(0x10000)).padStart(4, '0')
        return "$slug-$suffix"
    }

    fun manifest(id: String, version: Int? = null): MiniAppManifest? = synchronized(lock) {
        val v = version ?: currentVersion(id) ?: return null
        val file = File(versionDir(id, v), "app.json")
        if (!file.isFile) return null
        parseManifest(file.readText(Charsets.UTF_8)).getOrNull()
    }

    fun files(id: String, version: Int? = null): Map<String, Long> = synchronized(lock) {
        val v = version ?: currentVersion(id) ?: return emptyMap()
        val dir = versionDir(id, v)
        if (!dir.isDirectory) return emptyMap()
        val out = LinkedHashMap<String, Long>()
        dir.walkTopDown().filter { it.isFile }.forEach { f ->
            val rel = f.relativeTo(dir).path.replace('\\', '/')
            if (rel != "note.json") {
                out[rel] = f.length()
            }
        }
        out
    }

    internal fun readAllFiles(id: String, version: Int? = null): Map<String, ByteArray> = synchronized(lock) {
        val v = version ?: currentVersion(id) ?: return emptyMap()
        val dir = versionDir(id, v)
        if (!dir.isDirectory) return emptyMap()
        val out = LinkedHashMap<String, ByteArray>()
        dir.walkTopDown().filter { it.isFile }.forEach { f ->
            val rel = f.relativeTo(dir).path.replace('\\', '/')
            if (rel != "note.json") {
                out[rel] = f.readBytes()
            }
        }
        out
    }

    fun read(id: String, path: String, version: Int? = null): ByteArray? = synchronized(lock) {
        if (pathIssue(path) != null) return null
        val v = version ?: currentVersion(id) ?: return null
        val f = File(versionDir(id, v), path)
        if (f.isFile) f.readBytes() else null
    }

    fun uiDir(id: String): File? = synchronized(lock) {
        val v = currentVersion(id) ?: return null
        File(versionDir(id, v), "ui").takeIf { it.isDirectory }
    }

    fun versions(id: String): List<VersionInfo> = synchronized(lock) {
        val dir = File(appDir(id), "versions")
        if (!dir.isDirectory) return emptyList()
        dir.listFiles()?.mapNotNull { d ->
            val v = d.name.toIntOrNull() ?: return@mapNotNull null
            val noteFile = File(d, "note.json")
            val noteDoc = if (noteFile.isFile) {
                runCatching { indexJson.decodeFromString(NoteDoc.serializer(), noteFile.readText(Charsets.UTF_8)) }.getOrNull()
            } else {
                null
            }
            VersionInfo(v, noteDoc?.atMs ?: 0L, noteDoc?.note.orEmpty())
        }?.sortedByDescending { it.version } ?: emptyList()
    }

    fun create(
        manifest: MiniAppManifest,
        files: Map<String, ByteArray>,
        origin: AppOrigin,
        note: String,
        conversationId: String? = null,
    ): MiniAppEntry {
        val entry = synchronized(lock) {
            root.mkdirs()
            val apps = loadIndex().toMutableList()
            val existingIds = apps.map { it.id }.toSet()
            var id = newId(manifest.name)
            while (id in existingIds || appDir(id).exists()) {
                id = newId(manifest.name)
            }
            val uniqueName = uniqueName(manifest.name, apps, excludeId = null)
            val savedManifest = if (uniqueName == manifest.name) manifest else manifest.copy(name = uniqueName)
            val now = clock()
            val vDir = versionDir(id, 1)
            writeVersionDir(vDir, savedManifest, files, NoteDoc(now, note))
            File(dataDir(id), "snapshots").mkdirs()
            filesDir(id).mkdirs()
            val dbFile = dbFile(id)
            dbFile.parentFile?.mkdirs()
            opener.open(dbFile, false).use { SchemaSql.init(it, savedManifest) }
            atomicWriteText(File(appDir(id), "current"), "1")
            val e = MiniAppEntry(
                id = id,
                name = uniqueName,
                version = 1,
                createdMs = now,
                updatedMs = now,
                usedMs = now,
                origin = origin,
                conversationId = conversationId,
            )
            apps += e
            saveIndex(apps)
            dataVersions[id] = 1L
            e
        }
        notifyChanged(entry.id)
        return entry
    }

    fun commit(
        id: String,
        manifest: MiniAppManifest,
        files: Map<String, ByteArray>,
        plan: SchemaPlan,
        note: String,
        zone: ZoneId = ZoneId.systemDefault(),
    ): MiniAppEntry {
        val entry = synchronized(lock) {
            val apps = loadIndex().toMutableList()
            val idx = apps.indexOfFirst { it.id == id }
            check(idx >= 0) { "no mini app \"$id\"" }
            val current = apps[idx]
            val baseVersion = current.version

            val nextVersion = baseVersion + 1
            val now = clock()
            val uniqueName = uniqueName(manifest.name, apps, excludeId = id)
            val savedManifest = if (uniqueName == manifest.name) manifest else manifest.copy(name = uniqueName)

            val stageDir = File(appDir(id), "versions/.stage-$nextVersion")
            val targetDir = versionDir(id, nextVersion)
            val snapStage = File(dataDir(id), "snapshots/.stage-$baseVersion.db")
            val snapTarget = snapshotFile(id, baseVersion)
            var snapCreated = false
            var movedVersion = false
            val oldIndex = apps.toList()
            val oldCurrentText = File(appDir(id), "current").takeIf { it.isFile }?.readText(Charsets.UTF_8)

            try {
                if (stageDir.exists()) stageDir.deleteRecursively()
                writeVersionDir(stageDir, savedManifest, files, NoteDoc(now, note))

                if (plan.steps.isNotEmpty()) {
                    closeHandles(id)
                    snapStage.parentFile?.mkdirs()
                    if (snapStage.exists()) snapStage.delete()
                    opener.open(dbFile(id), false).use { db ->
                        db.checkpoint()
                        db.vacuumInto(snapStage)
                    }
                    opener.open(snapStage, false).use { snapDb ->
                        snapDb.query("PRAGMA journal_mode=DELETE")
                        snapDb.exec(
                            "INSERT OR REPLACE INTO ${SchemaSql.META_TABLE} (key, value) VALUES (?, ?)",
                            listOf("snapshot_at", now.toString()),
                        )
                    }
                    snapCreated = true
                    opener.open(dbFile(id), false).use { db ->
                        SchemaDiff.apply(db, plan, zone)
                    }
                }

                moveAtomic(stageDir, targetDir)
                movedVersion = true
                if (snapCreated) {
                    moveAtomic(snapStage, snapTarget)
                    pruneSnapshots(id)
                }
                atomicWriteText(File(appDir(id), "current"), nextVersion.toString())

                val updated = current.copy(
                    name = uniqueName,
                    version = nextVersion,
                    updatedMs = now,
                )
                apps[idx] = updated
                saveIndex(apps)
                pruneVersions(id, nextVersion)
                bumpDataVersion(id)
                updated
            } catch (e: Throwable) {
                if (snapCreated && snapStage.isFile) {
                    closeHandles(id)
                    runCatching { copyFile(snapStage, dbFile(id)) }
                } else if (snapCreated && snapTarget.isFile) {
                    closeHandles(id)
                    runCatching { copyFile(snapTarget, dbFile(id)) }
                }
                if (movedVersion) runCatching { targetDir.deleteRecursively() }
                runCatching { stageDir.deleteRecursively() }
                runCatching { snapStage.delete() }
                oldCurrentText?.let { runCatching { atomicWriteText(File(appDir(id), "current"), it) } }
                runCatching { saveIndex(oldIndex) }
                throw e
            }
        }
        notifyChanged(entry.id)
        return entry
    }

    fun rollback(id: String, targetVersion: Int, useSnapshot: Boolean): RollbackResult {
        val result = synchronized(lock) {
            val apps = loadIndex().toMutableList()
            val idx = apps.indexOfFirst { it.id == id }
            if (idx < 0) return RollbackResult.NoSnapshot
            val current = apps[idx]
            val targetManifest = manifest(id, targetVersion) ?: return RollbackResult.NoSnapshot
            val currentManifest = manifest(id, current.version) ?: return RollbackResult.NoSnapshot

            val compatible = isSubset(targetManifest, currentManifest)
            if (compatible) {
                val unique = uniqueName(targetManifest.name, apps, excludeId = id)
                atomicWriteText(File(appDir(id), "current"), targetVersion.toString())
                apps[idx] = current.copy(name = unique, version = targetVersion, updatedMs = clock())
                saveIndex(apps)
                bumpDataVersion(id)
                return@synchronized RollbackResult.Done
            }

            val snap = findMatchingSnapshot(id, targetManifest) ?: return@synchronized RollbackResult.NoSnapshot
            val (snapFile, snapAtMs) = snap
            if (!useSnapshot) {
                val newerRows = countRowsNewerThan(id, snapAtMs)
                return@synchronized RollbackResult.NeedsSnapshot(snapAtMs, newerRows)
            }

            val batchHigh = readBatchHigh(id)
            closeHandles(id)
            copyFile(snapFile, dbFile(id))
            opener.open(dbFile(id), false).use { db ->
                val snapBatchHigh = db.query("SELECT value FROM ${SchemaSql.META_TABLE} WHERE key = ?", listOf("batch_high"))
                    .rows.firstOrNull()?.firstOrNull()?.toString()?.toLongOrNull() ?: 0L
                val keep = maxOf(batchHigh, snapBatchHigh)
                db.exec(
                    "INSERT OR REPLACE INTO ${SchemaSql.META_TABLE} (key, value) VALUES (?, ?)",
                    listOf("batch_high", keep.toString()),
                )
            }
            val unique = uniqueName(targetManifest.name, apps, excludeId = id)
            atomicWriteText(File(appDir(id), "current"), targetVersion.toString())
            apps[idx] = current.copy(name = unique, version = targetVersion, updatedMs = clock())
            saveIndex(apps)
            bumpDataVersion(id)
            RollbackResult.Done
        }
        if (result == RollbackResult.Done) notifyChanged(id)
        return result
    }

    fun db(id: String): SqlDb {
        while (true) {
            awaitRestore()
            synchronized(lock) {
                if (restoreGate != null) return@synchronized
                return dbs.getOrPut(id) {
                    val f = dbFile(id)
                    f.parentFile?.mkdirs()
                    opener.open(f, false)
                }
            }
        }
    }

    fun readDb(id: String): SqlDb {
        while (true) {
            awaitRestore()
            synchronized(lock) {
                if (restoreGate != null) return@synchronized
                return readDbs.getOrPut(id) {
                    opener.open(dbFile(id), true)
                }
            }
        }
    }

    fun engine(id: String, zone: ZoneId): ActionEngine {
        val m = manifest(id) ?: error("no mini app \"$id\"")
        return ActionEngine(db(id), m, clock, zone) { bumpDataVersion(id) }
    }

    fun filesDir(id: String): File = File(dataDir(id), "files")

    fun dataVersion(id: String): Long = dataVersions[id] ?: 0L

    fun importData(id: String, sourceDb: File): Int {
        val count = synchronized(lock) {
            val m = manifest(id) ?: error("no mini app \"$id\"")
            val n = ImportedData.copy(sourceDb, db(id), m, opener)
            bumpDataVersion(id)
            n
        }
        notifyChanged(id)
        return count
    }

    /** Executes [block] under store lock only if the notice feed state and version still match. */
    fun <T> runIfNoticeFeedCurrent(
        id: String,
        version: Int,
        feedId: String,
        expectedState: FeedState,
        block: (MiniAppManifest) -> T,
    ): T? {
        while (true) {
            awaitRestore()
            synchronized(lock) {
                if (restoreGate != null) return@synchronized
                val e = loadIndex().firstOrNull { it.id == id } ?: return null
                if (e.version != version) return null
                val st = e.feeds[feedId] ?: return null
                if (!st.enabled || st != expectedState) return null
                val m = manifest(id, version) ?: return null
                val feed = m.feeds.firstOrNull { it.id == feedId } ?: return null
                if (feed.on.notification == null) return null
                return block(m)
            }
        }
    }

    fun closeAll(wait: Boolean = false) {
        synchronized(lock) {
            dbs.values.forEach { db -> runCatching { db.close() } }
            dbs.clear()
            readDbs.values.forEach { db -> runCatching { db.close() } }
            readDbs.clear()
        }
    }

    fun beginRestore() {
        synchronized(lock) {
            if (restoreGate == null) restoreGate = CountDownLatch(1)
            closeAll(wait = true)
        }
    }

    fun endRestore() {
        val gate = synchronized(lock) {
            restoreGate.also { restoreGate = null }
        }
        gate?.countDown()
    }

    fun delete(id: String) {
        synchronized(lock) {
            closeHandles(id)
            appDir(id).deleteRecursively()
            val apps = loadIndex().filterNot { it.id == id }
            saveIndex(apps)
            dataVersions.remove(id)
        }
        notifyChanged(id)
    }

    private fun awaitRestore() {
        val gate = restoreGate ?: return
        if (!gate.await(restoreWaitMs, TimeUnit.MILLISECONDS)) {
            throw IllegalStateException("Timed out waiting for restore")
        }
    }

    private fun closeHandles(id: String) {
        dbs.remove(id)?.let { runCatching { it.close() } }
        readDbs.remove(id)?.let { runCatching { it.close() } }
    }

    internal fun bumpDataVersion(id: String) {
        dataVersions.compute(id) { _, v -> (v ?: 0L) + 1L }
    }

    private fun appDir(id: String) = File(root, id)
    private fun dataDir(id: String) = File(appDir(id), "data")
    private fun dbFile(id: String) = File(dataDir(id), "app.db")
    private fun versionDir(id: String, v: Int) = File(appDir(id), "versions/$v")
    private fun snapshotFile(id: String, v: Int) = File(dataDir(id), "snapshots/$v.db")

    private fun currentVersion(id: String): Int? =
        File(appDir(id), "current").takeIf { it.isFile }?.readText(Charsets.UTF_8)?.trim()?.toIntOrNull()

    private fun loadIndex(): List<MiniAppEntry> {
        val f = indexFile
        if (!f.isFile) return emptyList()
        return runCatching {
            indexJson.decodeFromString(IndexDoc.serializer(), f.readText(Charsets.UTF_8)).apps
        }.getOrElse {
            val quarantine = File(root, "index.json.corrupt-${clock()}")
            runCatching { f.renameTo(quarantine) }
            emptyList()
        }
    }

    private fun saveIndex(apps: List<MiniAppEntry>) {
        root.mkdirs()
        atomicWriteText(indexFile, indexJson.encodeToString(IndexDoc.serializer(), IndexDoc(apps)))
    }

    private fun uniqueName(desired: String, apps: List<MiniAppEntry>, excludeId: String?): String {
        val existing = apps.filter { it.id != excludeId }.map { it.name.lowercase() }.toSet()
        if (desired.lowercase() !in existing) return desired
        var n = 2
        while ("$desired ($n)".lowercase() in existing) n++
        return "$desired ($n)"
    }

    private fun writeVersionDir(
        dir: File,
        manifest: MiniAppManifest,
        files: Map<String, ByteArray>,
        note: NoteDoc,
    ) {
        dir.mkdirs()
        files.forEach { (path, bytes) ->
            if (path == "app.json" || path == "note.json") return@forEach
            require(pathIssue(path) == null) { "$path: ${pathIssue(path)}" }
            val out = File(dir, path)
            out.parentFile?.mkdirs()
            writeDurableBytes(out, bytes)
        }
        writeDurableBytes(
            File(dir, "app.json"),
            MiniAppJson.encodeToString(MiniAppManifest.serializer(), manifest).toByteArray(Charsets.UTF_8),
        )
        writeDurableBytes(
            File(dir, "note.json"),
            indexJson.encodeToString(NoteDoc.serializer(), note).toByteArray(Charsets.UTF_8),
        )
    }

    private fun writeDurableBytes(target: File, bytes: ByteArray) {
        java.io.FileOutputStream(target).use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
    }

    private fun isSubset(target: MiniAppManifest, current: MiniAppManifest): Boolean {
        for ((tName, tTable) in target.tables) {
            val cTable = current.tables[tName] ?: return false
            for ((cName, cDecl) in tTable.columns) {
                val curCol = cTable.columns[cName] ?: return false
                if (curCol.type != cDecl.type) return false
                if (curCol.required != cDecl.required) return false
                if (cDecl.type == ColType.enum && !cDecl.values.containsAll(curCol.values)) return false
            }
        }
        return true
    }

    private fun findMatchingSnapshot(id: String, target: MiniAppManifest): Pair<File, Long>? {
        val dir = File(dataDir(id), "snapshots")
        if (!dir.isDirectory) return null
        val candidates = dir.listFiles { f -> f.isFile && f.name.endsWith(".db") && !f.name.startsWith('.') }
            ?.sortedByDescending { it.nameWithoutExtension.toIntOrNull() ?: -1 }
            ?: return null
        for (f in candidates) {
            val match = runCatching {
                opener.open(f, true).use { db ->
                    val tables = db.query("SELECT name FROM sqlite_master WHERE type='table'")
                        .rows.mapNotNull { it.firstOrNull()?.toString() }.toSet()
                    if (!target.tables.keys.all { it in tables }) return@use null
                    for ((tName, tDecl) in target.tables) {
                        val physCols = db.query("PRAGMA table_info(${SchemaSql.quote(tName)})")
                            .rows.associate { row ->
                                row[1].toString() to row[2].toString().uppercase()
                            }
                        for (internalCol in SchemaSql.INTERNAL_COLUMNS) {
                            if (internalCol !in physCols) return@use null
                        }
                        for ((colName, colDecl) in tDecl.columns) {
                            val physType = physCols[colName] ?: return@use null
                            if (physType != SchemaSql.sqlType(colDecl.type)) return@use null
                        }
                    }
                    val at = db.query("SELECT value FROM ${SchemaSql.META_TABLE} WHERE key = ?", listOf("snapshot_at"))
                        .rows.firstOrNull()?.firstOrNull()?.toString()?.toLongOrNull() ?: f.lastModified()
                    f to at
                }
            }.getOrNull()
            if (match != null) return match
        }
        return null
    }

    private fun countRowsNewerThan(id: String, atMs: Long): Int = runCatching {
        db(id).query("SELECT count(*) FROM ${SchemaSql.LOG_TABLE} WHERE at > ?", listOf(atMs))
            .rows.firstOrNull()?.firstOrNull()?.let { (it as? Number)?.toInt() ?: it.toString().toIntOrNull() } ?: 0
    }.getOrDefault(0)

    private fun readBatchHigh(id: String): Long = runCatching {
        db(id).query("SELECT value FROM ${SchemaSql.META_TABLE} WHERE key = ?", listOf("batch_high"))
            .rows.firstOrNull()?.firstOrNull()?.toString()?.toLongOrNull() ?: 0L
    }.getOrDefault(0L)

    private fun pruneVersions(id: String, current: Int) {
        val dir = File(appDir(id), "versions")
        val all = dir.listFiles { f -> f.isDirectory && f.name.toIntOrNull() != null }
            ?.sortedByDescending { it.name.toInt() } ?: return
        var kept = 0
        for (d in all) {
            val v = d.name.toInt()
            if (v == current || kept < KEEP_VERSIONS) {
                kept++
            } else {
                d.deleteRecursively()
            }
        }
    }

    private fun pruneSnapshots(id: String) {
        val dir = File(dataDir(id), "snapshots")
        val all = dir.listFiles { f -> f.isFile && f.name.endsWith(".db") && !f.name.startsWith('.') }
            ?.sortedByDescending { it.nameWithoutExtension.toIntOrNull() ?: -1 } ?: return
        all.drop(KEEP_SNAPSHOTS).forEach { it.delete() }
    }

    private fun moveAtomic(from: File, to: File) {
        to.parentFile?.mkdirs()
        if (from.isDirectory && to.exists()) to.deleteRecursively()
        try {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun atomicWriteText(target: File, text: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, ".${target.name}.tmp")
        val bytes = text.toByteArray(Charsets.UTF_8)
        java.io.FileOutputStream(tmp).use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
        moveAtomic(tmp, target)
    }

    private fun copyFile(from: File, to: File) {
        to.parentFile?.mkdirs()
        val tmp = File(to.parentFile, ".${to.name}.restore")
        from.inputStream().use { input ->
            java.io.FileOutputStream(tmp).use { out ->
                input.copyTo(out)
                out.flush()
                out.fd.sync()
            }
        }
        File(to.parentFile, "${to.name}-wal").delete()
        File(to.parentFile, "${to.name}-shm").delete()
        File(to.parentFile, "${to.name}-journal").delete()
        moveAtomic(tmp, to)
    }

    companion object {
        const val KEEP_VERSIONS = 20
        const val KEEP_SNAPSHOTS = 3
        const val RESTORE_WAIT_MS = 30_000L
        @Volatile internal var restoreWaitMs: Long = RESTORE_WAIT_MS
        val ID = Regex("^[a-z0-9]+(-[a-z0-9]+)*-[0-9a-f]{4}$")

        fun pathIssue(path: String): String? {
            if (path.isBlank()) return "path is blank"
            if (path.startsWith('/') || '\\' in path) return "path must be relative with forward slashes"
            val parts = path.split('/')
            if (parts.any { it.isEmpty() || it == "." || it == ".." }) {
                return "path has invalid segment"
            }
            return null
        }
    }
}
