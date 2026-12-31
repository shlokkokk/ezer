package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.MiniAppJson
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.parseManifest
import com.shlok.ezer.core.engine.workspace.FileSaver
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** When and why a version was saved. [origin] is only for the case that the list of apps is lost. */
@Serializable
internal data class VersionNote(val atMs: Long, val note: String, val origin: AppOrigin? = null)

/** The files of one mini app. The names are part of what is saved already. */
internal class AppFolder(private val dir: File, private val id: String) {
    private val versionsDir = dir.resolve("versions")
    private val pointer = dir.resolve("current")
    val database = dir.resolve("data/app.db")
    val ownFiles = dir.resolve("data/files")
    private val snapshotsDir = dir.resolve("data/snapshots")

    fun current(): Int = pointer.readText().trim().toIntOrNull() ?: error("bad current version of $id")

    fun makeCurrent(version: Int) { FileSaver.write(pointer, version.toString(), durable = true) }

    fun versions(): List<Int> = versionsDir.list().orEmpty().mapNotNull { it.toIntOrNull() }.sorted()

    fun version(n: Int): File = versionsDir.resolve("$n")

    /** Where a version is put together before it gets its place. */
    fun unfinished(n: Int): File = versionsDir.resolve("$n$UNFINISHED")

    fun note(n: Int): VersionNote = JSON.decodeFromString(VersionNote.serializer(), version(n).resolve(NOTE).readText())

    fun manifest(n: Int): MiniAppManifest = parseManifest(version(n).resolve(MANIFEST).readText()).getOrThrow()

    fun snapshot(n: Int): File = snapshotsDir.resolve("$n.db")

    fun unfinishedSnapshot(n: Int): File = snapshotsDir.resolve("$n.db$UNFINISHED")

    fun snapshots(): List<File> = files { it.endsWith(".db") }

    fun unfinishedSnapshots(): List<File> = files { it.endsWith(".db$UNFINISHED") }

    private fun files(named: (String) -> Boolean): List<File> = snapshotsDir.listFiles().orEmpty().filter { it.isFile && named(it.name) && versionOf(it) != null }

    /** The version whose data is in a copy. */
    fun versionOf(snapshot: File): Int? = snapshot.name.substringBefore(".db").takeIf { name -> name.all { it in '0'..'9' } }?.toIntOrNull()

    fun delete() { dir.deleteRecursively() }

    companion object {
        const val MANIFEST = "app.json"
        const val NOTE = "note.json"
        private const val UNFINISHED = ".tmp"
        val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        fun write(to: File, m: MiniAppManifest, files: Map<String, ByteArray>, note: VersionNote) {
            to.mkdirs()
            for ((path, bytes) in files) to.resolve(path).apply { parentFile.mkdirs() }.writeBytes(bytes)
            to.resolve(MANIFEST).writeText(MiniAppJson.encodeToString(MiniAppManifest.serializer(), m))
            to.resolve(NOTE).writeText(JSON.encodeToString(VersionNote.serializer(), note))
        }

        fun move(from: File, to: File) { Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }

        /** What SQLite keeps next to a database. It belongs to exactly that one. */
        fun besides(database: File): List<File> = listOf("-wal", "-shm", "-journal").map { File(database.path + it) }
    }
}
