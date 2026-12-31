package com.shlok.ezer.core.engine.export

import com.shlok.ezer.core.export.ExportManifest
import com.shlok.ezer.core.export.ExportSink
import com.shlok.ezer.core.export.ManifestEntry
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Writes below [root] and nowhere else. */
class DirectoryExportSink(private val root: File) : ExportSink {
    override fun open(path: String): OutputStream {
        val file = File(root, ExportNames.entryPath(path))
        Files.createDirectories(file.parentFile.toPath())
        return file.outputStream()
    }
}

/** The finished files of one export. [check] runs between pieces of a copy: throw there to cancel. A failed target is removed. */
object ExportPackage {
    const val MANIFEST = "manifest.json"
    private val json = Json { prettyPrint = true; encodeDefaults = true }

    fun contentEntries(root: File, check: () -> Unit = {}): List<ManifestEntry> = contentFiles(root).map { (path, file) ->
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = file.inputStream().use { input -> pieces(input, check) { buffer, count -> digest.update(buffer, 0, count) } }
        ManifestEntry(path, bytes, hex(digest))
    }

    fun writeManifest(root: File, manifest: ExportManifest) =
        DirectoryExportSink(root).open(MANIFEST).use { it.write(json.encodeToString(ExportManifest.serializer(), manifest).toByteArray()) }

    fun zip(root: File, out: File, check: () -> Unit = {}) = target(out) {
        // Bad paths have to show before the target exists.
        val files = files(root)
        files.keys.forEach(ExportNames::entryPath)
        Files.createDirectories(out.absoluteFile.parentFile.toPath())
        ZipOutputStream(out.outputStream().buffered()).use { zip -> add(zip, files, "", check) }
    }

    /** Leaves [zip] open. */
    fun addTo(zip: ZipOutputStream, root: File, folder: String, check: () -> Unit = {}) = add(zip, files(root), "$folder/", check)

    /** False if there is not exactly one file next to the manifest. */
    fun copySingle(root: File, out: File, check: () -> Unit = {}): Boolean {
        val only = contentFiles(root).entries.singleOrNull()?.value ?: return false
        target(out) {
            Files.createDirectories(out.absoluteFile.parentFile.toPath())
            only.inputStream().use { input -> out.outputStream().use { output -> pieces(input, check) { buffer, count -> output.write(buffer, 0, count) } } }
        }
        return true
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input -> pieces(input, {}) { buffer, count -> digest.update(buffer, 0, count) } }
        return hex(digest)
    }

    private fun add(zip: ZipOutputStream, files: Map<String, File>, folder: String, check: () -> Unit) {
        val paths = files.mapKeys { ExportNames.entryPath(folder + it.key) }
        for ((path, file) in paths) {
            file.inputStream().use { input ->
                zip.putNextEntry(ZipEntry(path))
                pieces(input, check) { buffer, count -> zip.write(buffer, 0, count) }
                zip.closeEntry()
            }
        }
    }

    private inline fun target(out: File, write: () -> Unit) {
        try {
            write()
        } catch (e: Throwable) {
            out.delete()
            throw e
        }
    }

    private inline fun pieces(input: InputStream, check: () -> Unit, use: (ByteArray, Int) -> Unit): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            check()
            val count = input.read(buffer)
            if (count < 0) return total
            use(buffer, count)
            total += count
        }
    }

    private fun contentFiles(root: File): Map<String, File> = files(root).filterKeys { it != MANIFEST }

    /** Regular files by path. Links are left out and not followed. */
    private fun files(root: File): Map<String, File> {
        val found = sortedMapOf<String, File>()
        if (!root.isDirectory) return found
        val base = root.toPath()
        Files.walkFileTree(base, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isRegularFile) found[base.relativize(file).joinToString("/")] = file.toFile()
                return FileVisitResult.CONTINUE
            }
        })
        return found
    }

    private fun hex(digest: MessageDigest) = digest.digest().joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }
}
