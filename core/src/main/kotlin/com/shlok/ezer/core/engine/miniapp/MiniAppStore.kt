package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.FeedDecl
import com.shlok.ezer.core.miniapp.FeedState
import com.shlok.ezer.core.miniapp.MiniAppEntry
import com.shlok.ezer.core.miniapp.MiniAppJson
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.RollbackResult
import com.shlok.ezer.core.miniapp.SchemaPlan
import com.shlok.ezer.core.miniapp.SqlDb
import com.shlok.ezer.core.miniapp.SqlOpener
import com.shlok.ezer.core.miniapp.VersionInfo
import com.shlok.ezer.core.miniapp.parseManifest
import com.shlok.ezer.core.engine.workspace.DamagedFiles
import com.shlok.ezer.core.engine.workspace.FileSaver
import java.io.File
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.serialization.Serializable

/** All mini apps: their versions, their data, and the list of them. What fails halfway leaves everything as it was. */
class MiniAppStore(
    val root: File,
    private val opener: SqlOpener,
    val clock: () -> Long,
    private val random: Random = Random.Default,
    private val restoreWaitMs: Long = RESTORE_WAIT_MS,
) {
    /** Called with the id after the data or the version of an app changed. */
    var onChange: (String) -> Unit = {}

    private val lock = Any()
    private val open = HashMap<String, SqlDb>()
    private val openToRead = HashMap<String, SqlDb>()
    private val changes = ConcurrentHashMap<String, Long>()

    /** The apps that were looked at after a start, see [finishCommit]. */
    private val settled = HashSet<String>()

    /** There while a backup is put back. No database may be opened until it is done. */
    @Volatile
    private var restoring: CountDownLatch? = null

    private fun folder(id: String): AppFolder = if (ID.matches(id)) AppFolder(root.resolve(id), id) else throw noApp(id)

    private fun noApp(id: String) = NoSuchElementException("no mini app $id")

    // The list

    @Serializable
    private data class Index(val apps: List<MiniAppEntry> = emptyList())

    private val indexFile get() = root.resolve("index.json")

    fun list(): List<MiniAppEntry> = synchronized(lock) {
        val file = indexFile
        if (!file.isFile) emptyList() else runCatching { AppFolder.JSON.decodeFromString(Index.serializer(), file.readText()).apps }.getOrElse {
            DamagedFiles.quarantine(file, DamagedFiles.Quarantine.RenameCorrupt, clock())
            foundOnDisk().also { apps -> if (apps.isNotEmpty()) save(apps) }
        }
    }

    /** The apps without their list. An app whose origin is not known counts as made by someone else, and all feeds are off. */
    private fun foundOnDisk(): List<MiniAppEntry> = root.list().orEmpty().filter { ID.matches(it) }.sorted().mapNotNull { id ->
        runCatching {
            val folder = folder(id)
            val version = folder.current()
            val saved = folder.note(version)
            MiniAppEntry(id, folder.manifest(version).name, version, folder.note(folder.versions().first()).atMs, saved.atMs, saved.atMs, saved.origin ?: AppOrigin.Imported)
        }.getOrNull()
    }.sortedBy { it.createdMs }

    private fun save(apps: List<MiniAppEntry>) {
        root.mkdirs()
        FileSaver.write(indexFile, AppFolder.JSON.encodeToString(Index.serializer(), Index(apps)), durable = true)
    }

    fun entry(id: String): MiniAppEntry? = if (ID.matches(id)) list().firstOrNull { it.id == id } else null

    fun update(id: String, f: (MiniAppEntry) -> MiniAppEntry): Unit = synchronized(lock) {
        val apps = list()
        val old = apps.firstOrNull { it.id == id } ?: throw noApp(id)
        val new = f(old)
        require(new.id == id) { "update cannot change the id of $id" }
        // The last one bound to a chat is the one the chat works on.
        val bound = new.conversationId != null && new.conversationId != old.conversationId
        save(if (bound) apps - old + new else apps.map { if (it === old) new else it })
    }

    fun boundTo(conversationId: String): String? = list().lastOrNull { it.conversationId == conversationId }?.id

    fun newId(name: String): String = synchronized(lock) {
        val words = name.lowercase().split(NOT_IN_ID).filter { it.isNotEmpty() }.joinToString("-").take(LONGEST_NAME_IN_ID).trimEnd('-').ifEmpty { "app" }
        val taken = list().mapTo(HashSet()) { it.id }
        generateSequence { "$words-" + random.nextInt(0x10000).toString(16).padStart(4, '0') }.first { it !in taken && !root.resolve(it).exists() }
    }

    /** [m] with a number behind its name when another app has it already. */
    private fun withOwnName(m: MiniAppManifest, id: String?): MiniAppManifest {
        fun String.same() = trim().lowercase()
        val taken = list().filter { it.id != id }.mapTo(HashSet()) { it.name.same() }
        if (m.name.same() !in taken) return m
        return m.copy(name = generateSequence(2) { it + 1 }.map { "${m.name.trim()} ($it)" }.first { it.same() !in taken })
    }

    // Reading a version

    /** The name in the list counts for the current version, as it may have got a number later. */
    private fun named(id: String, version: Int, m: MiniAppManifest): MiniAppManifest = entry(id)?.takeIf { it.version == version && it.name != m.name }?.let { m.copy(name = it.name) } ?: m

    fun manifest(id: String, version: Int? = null): MiniAppManifest = synchronized(lock) {
        val folder = folder(id)
        if (version != null) folder.manifest(version) else folder.current().let { named(id, it, folder.manifest(it)) }
    }

    /** The files of a version with their sizes, without the ones Ezer writes. */
    fun files(id: String, version: Int? = null): Map<String, Long> = synchronized(lock) {
        val folder = folder(id)
        val dir = folder.version(version ?: folder.current())
        dir.walkTopDown().filter { it.isFile }.associateTo(sortedMapOf()) { it.relativeTo(dir).invariantSeparatorsPath to it.length() } - setOf(AppFolder.MANIFEST, AppFolder.NOTE)
    }

    fun read(id: String, path: String, version: Int? = null): ByteArray? {
        if (!ID.matches(id) || path != AppFolder.MANIFEST && pathIssue(path) != null) return null
        return synchronized(lock) {
            val folder = folder(id)
            val n = version ?: folder.current()
            val bytes = folder.version(n).resolve(path).takeIf { it.isFile }?.readBytes()
            val m = if (path == AppFolder.MANIFEST && version == null) bytes?.let { parseManifest(it.decodeToString()).getOrNull() } else null
            val named = m?.let { named(id, n, it) }
            if (named === m) bytes else MiniAppJson.encodeToString(MiniAppManifest.serializer(), named!!).toByteArray()
        }
    }

    fun uiDir(id: String): File = folder(id).let { it.version(it.current()) }

    fun versions(id: String): List<VersionInfo> = synchronized(lock) { folder(id).let { folder -> folder.versions().map { n -> folder.note(n).let { VersionInfo(n, it.atMs, it.note) } } } }

    // Saving

    fun create(requested: MiniAppManifest, files: Map<String, ByteArray>, origin: AppOrigin, conversationId: String?, note: String = ""): MiniAppEntry {
        check(files)
        return synchronized(lock) {
            val m = withOwnName(requested, null)
            val id = newId(m.name)
            val folder = folder(id)
            val now = clock()
            try {
                AppFolder.write(folder.version(1), m, files, VersionNote(now, note, origin))
                folder.makeCurrent(1)
                SchemaSql.init(db(id), m)
                MiniAppEntry(id, m.name, 1, now, now, now, origin, conversationId).also { save(list() + it) }
            } catch (e: Throwable) {
                close(id)
                folder.delete()
                throw e
            }
        }
    }

    /** A new version. The data follows [plan], after a copy of it was made for the way back. */
    fun commit(id: String, requested: MiniAppManifest, files: Map<String, ByteArray>, plan: SchemaPlan, note: String, zone: ZoneId = ZoneId.systemDefault()): MiniAppEntry {
        val folder = folder(id)
        check(files)
        val saved = synchronized(lock) {
            val m = withOwnName(requested, id)
            val before = list()
            val entry = before.firstOrNull { it.id == id } ?: throw noApp(id)
            val old = folder.current()
            val new = (folder.versions().maxOrNull() ?: 0) + 1
            val now = clock()
            val updated = entry.copy(name = m.name, version = new, updatedMs = now)
            val changesData = plan.steps.isNotEmpty()
            val snapshot = folder.snapshot(old)
            val taken = folder.unfinishedSnapshot(old)
            val replaced = File(snapshot.path + ".bak")
            var migrated = false
            try {
                folder.unfinished(new).deleteRecursively()
                AppFolder.write(folder.unfinished(new), m, files, VersionNote(now, note, entry.origin))
                if (changesData) {
                    takeSnapshot(id, taken, now)
                    SchemaDiff.apply(db(id), plan, zone)
                    migrated = true
                }
                AppFolder.move(folder.unfinished(new), folder.version(new))
                folder.makeCurrent(new)
                save(before.map { if (it.id == id) updated else it })
                if (changesData) {
                    if (snapshot.exists()) AppFolder.move(snapshot, replaced)
                    // Last, as an unfinished copy tells the next start how far this got.
                    AppFolder.move(taken, snapshot)
                }
            } catch (e: Throwable) {
                runCatching {
                    if (migrated) restore(id, folder, taken)
                    if (replaced.exists()) AppFolder.move(replaced, snapshot)
                    taken.delete()
                    folder.unfinished(new).deleteRecursively()
                    folder.version(new).deleteRecursively()
                    folder.makeCurrent(old)
                    save(before)
                }.exceptionOrNull()?.let(e::addSuppressed)
                throw e
            }
            replaced.delete()
            folder.versions().dropLast(KEEP_VERSIONS).filter { it != new }.forEach { folder.version(it).deleteRecursively() }
            folder.snapshots().sortedByDescending(::takenAt).drop(KEEP_SNAPSHOTS).forEach { (AppFolder.besides(it) + it).forEach(File::delete) }
            updated
        }
        changed(id)
        return saved
    }

    /** Back to [version]. The data stays when that version can work with it, and else comes from a copy, which [useSnapshot] has to allow. */
    fun rollback(id: String, version: Int, useSnapshot: Boolean): RollbackResult {
        val result = synchronized(lock) {
            val folder = folder(id)
            require(version in folder.versions()) { "no version $version of $id" }
            val target = folder.manifest(version)
            if (!worksWithData(id, target)) {
                val there = folder.versions()
                val copy = folder.snapshots().filter { file -> folder.versionOf(file).let { it in there && folder.manifest(it!!).tables == target.tables } }
                    .associateWith(::takenAt).maxByOrNull { it.value } ?: return@synchronized RollbackResult.NoSnapshot
                if (!useSnapshot) return@synchronized RollbackResult.NeedsSnapshot(copy.value, newerRows(db(id), copy.value))
                restore(id, folder, copy.key)
            }
            val name = withOwnName(target, id).name
            val apps = list()
            folder.makeCurrent(version)
            save(apps.map { if (it.id == id) it.copy(name = name, version = version, updatedMs = clock()) else it })
            RollbackResult.Done
        }
        if (result == RollbackResult.Done) changed(id)
        return result
    }

    private fun worksWithData(id: String, target: MiniAppManifest): Boolean {
        val now = manifest(id).tables
        return target.tables.all { (table, t) ->
            val there = db(id).columnTypes(table)
            there.isNotEmpty() && t.columns.all { (name, c) -> there[name].equals(SchemaSql.sqlType(c.type), ignoreCase = true) && now[table]?.columns?.get(name).let { it == null || it.type == c.type } }
        }
    }

    private fun newerRows(db: SqlDb, atMs: Long): Int = MiniAppPackage.tablesOfApp(db)
        .sumOf { (db.query("SELECT count(*) FROM ${SchemaSql.quote(it)} WHERE _created > ? OR _updated > ?", listOf(atMs, atMs)).rows.single().single() as Long).toInt() }

    // Copies of the data

    private fun takeSnapshot(id: String, to: File, now: Long) {
        to.parentFile.mkdirs()
        to.delete()
        db(id).vacuumInto(to)
        opener.open(to, false).use {
            it.exec("INSERT OR REPLACE INTO ${SchemaSql.META_TABLE} (key, value) VALUES (?, ?)", listOf(TAKEN_AT, now.toString()))
            it.exec("PRAGMA journal_mode=DELETE")
        }
        AppFolder.besides(to).forEach(File::delete)
    }

    private fun takenAt(snapshot: File): Long = runCatching {
        opener.open(snapshot, true).use { (it.query("SELECT value FROM ${SchemaSql.META_TABLE} WHERE key = ?", listOf(TAKEN_AT)).rows.single().single() as String).toLong() }
    }.getOrElse { snapshot.lastModified() }

    /** The data in use stays until the copy is complete, so stopping halfway never leaves an app without data. */
    private fun restore(id: String, folder: AppFolder, from: File) {
        val highest = ChangeLog(db(id)).highest()
        close(id)
        val copy = File(folder.database.path + ".restoring")
        try {
            from.copyTo(copy, overwrite = true)
            AppFolder.besides(folder.database).forEach(File::delete)
            AppFolder.move(copy, folder.database)
        } finally {
            copy.delete()
        }
        val db = db(id)
        db.tx {
            db.exec("DELETE FROM ${SchemaSql.META_TABLE} WHERE key = ?", listOf(TAKEN_AT))
            // Numbers given since then stay used, or an old undo button would take back something new.
            ChangeLog(db).run { keepHighest(maxOf(highest, highest())) }
        }
    }

    /** The phone may have stopped in the middle of [commit]: then the data already is the new one, but the version is not. */
    private fun finishCommit(id: String, folder: AppFolder) {
        if (!settled.add(id)) return
        for (copy in folder.unfinishedSnapshots()) {
            val complete = runCatching { opener.open(copy, true).use { it.query("SELECT 1 FROM ${SchemaSql.META_TABLE} WHERE key = ?", listOf(TAKEN_AT)).rows.isNotEmpty() } }.getOrDefault(false)
            val version = folder.versionOf(copy)
            if (complete && version == folder.current()) restore(id, folder, copy)
            if (complete && version != null && version != folder.current()) AppFolder.move(copy, folder.snapshot(version)) else (AppFolder.besides(copy) + copy).forEach(File::delete)
        }
        val current = folder.current()
        val apps = list()
        if (apps.any { it.id == id && it.version != current }) save(apps.map { if (it.id == id) it.copy(name = withOwnName(folder.manifest(current), id).name, version = current) else it })
    }

    // Data

    fun db(id: String): SqlDb = synchronized(lock) {
        val folder = folder(id)
        waitForRestore()
        finishCommit(id, folder)
        open.getOrPut(id) { opener.open(folder.database.apply { parentFile.mkdirs() }, false) }
    }

    /** A second connection that cannot write. */
    fun readDb(id: String): SqlDb = synchronized(lock) {
        db(id)
        openToRead.getOrPut(id) { opener.open(folder(id).database, true) }
    }

    fun engine(id: String, zone: ZoneId): ActionEngine = ActionEngine(db(id), manifest(id), clock, zone) { changed(id) }

    /** Runs [write] only while [feed] is still on just like that. The user may have changed it while the model read the notification. */
    internal fun runIfNoticeFeedCurrent(id: String, version: Int, feed: FeedDecl, state: FeedState, write: () -> ActionResult): ActionResult? = synchronized(lock) {
        waitForRestore()
        val now = entry(id)
        val current = now != null && now.version == version && state.enabled && now.feeds[feed.id] == state && feed.on.notification != null && feed in manifest(id).feeds
        if (current) write() else null
    }

    fun filesDir(id: String): File = folder(id).ownFiles

    /** Goes up with each change, so that a page can ask whether there is something new. */
    fun dataVersion(id: String): Long = changes[id] ?: 0L

    fun importData(id: String, source: File): Int = synchronized(lock) { ImportedData.copy(source, db(id), manifest(id), opener) }.also { changed(id) }

    private fun changed(id: String) {
        changes.merge(id, 1L, Long::plus)
        onChange(id)
    }

    private fun close(id: String) { listOfNotNull(openToRead.remove(id), open.remove(id)).forEach { runCatching { it.close() } } }

    private fun closeOpen() {
        (open.keys + openToRead.keys).forEach(::close)
        settled.clear()
    }

    /** [reopened]: other files are there now, so every page has to read again. */
    fun closeAll(reopened: Boolean = false) {
        synchronized(lock) { closeOpen(); if (reopened) list() else emptyList() }.forEach { changed(it.id) }
    }

    fun beginRestore(): Unit = synchronized(lock) {
        restoring = CountDownLatch(1)
        closeOpen()
    }

    fun endRestore() {
        restoring?.countDown()
        restoring = null
        list().forEach { changed(it.id) }
    }

    private fun waitForRestore() {
        check(restoring?.await(restoreWaitMs, TimeUnit.MILLISECONDS) ?: true) { "A backup restore is in progress, so the mini app database cannot be opened right now" }
    }

    fun delete(id: String): Unit = synchronized(lock) {
        if (!ID.matches(id)) return
        close(id)
        folder(id).delete()
        val apps = list()
        if (apps.any { it.id == id }) save(apps.filter { it.id != id })
    }

    companion object {
        const val KEEP_VERSIONS: Int = 20
        const val KEEP_SNAPSHOTS: Int = 3
        val ID: Regex = Regex("^[a-z0-9]+(-[a-z0-9]+)*-[0-9a-f]{4}$")
        private const val RESTORE_WAIT_MS = 30_000L
        private const val TAKEN_AT = "snapshot_at"
        private const val LONGEST_NAME_IN_ID = 32
        private val NOT_IN_ID = Regex("[^a-z0-9]+")
        private val PATH = Regex("[a-zA-Z0-9_\\-./]+")

        /** Why a file cannot be saved at [path], null when it can. */
        fun pathIssue(path: String): String? {
            val parts = path.split('/')
            return when {
                !PATH.matches(path) -> "only letters, digits, _ - . / are allowed"
                path.startsWith("/") -> "must be relative"
                ".." in parts -> "must not contain .."
                parts.any { it.isEmpty() || it == "." } -> "empty or . segment"
                path == AppFolder.MANIFEST || path == AppFolder.NOTE -> "$path is reserved"
                else -> null
            }
        }

        private fun check(files: Map<String, ByteArray>) {
            for (path in files.keys) pathIssue(path)?.let { throw IllegalArgumentException("bad file path \"$path\": $it") }
        }
    }
}
