package com.shlok.ezer.core.engine.sandbox

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.COPY_ATTRIBUTES
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermission
import java.util.zip.GZIPInputStream

/** [skipped] lists at most the first [ImageUnpacker.MAX_SKIPPED_NAMES] names, [skippedTotal] counts all. */
internal data class Unpacked(val files: Int, val dirs: Int, val symlinks: Int, val hardlinksCopied: Int, val skipped: List<String>, val skippedTotal: Int)

internal class UnsafeImageException(message: String) : Exception(message)

/** Unpacks the system image into an own folder. Nothing in the archive can write outside it. */
internal object ImageUnpacker {
    const val MAX_BYTES = 1L shl 30
    const val MAX_ENTRIES = 200_000
    const val MAX_SKIPPED_NAMES = 1000

    fun unpackGz(tarGz: InputStream, into: File, maxBytes: Long = MAX_BYTES, maxEntries: Int = MAX_ENTRIES): Unpacked =
        unpack(GZIPInputStream(tarGz, 64 * 1024), into, maxBytes, maxEntries)

    fun unpack(tar: InputStream, into: File, maxBytes: Long = MAX_BYTES, maxEntries: Int = MAX_ENTRIES): Unpacked =
        Unpacking(TarReader(tar), into.toPath(), maxBytes, maxEntries).run()

    /** Deletes a tree. Links are removed, never followed, and locked folders are opened first. */
    fun deleteTree(top: File) {
        val open = ArrayDeque<Path>()
        val folders = ArrayList<Path>()
        open.add(top.toPath())
        while (open.isNotEmpty()) {
            val path = open.removeLast()
            val attributes = attributesOf(path) ?: continue
            if (!attributes.isDirectory) {
                Files.deleteIfExists(path)
                continue
            }
            runCatching { path.allow(OWNER_ALL) }
            folders.add(path)
            try {
                Files.newDirectoryStream(path).use { it.forEach(open::add) }
            } catch (_: NoSuchFileException) {
            }
        }
        for (folder in folders.asReversed()) Files.deleteIfExists(folder)
    }
}

private class Unpacking(private val tar: TarReader, private val top: Path, private val maxBytes: Long, private val maxEntries: Int) {
    private var written = 0L
    private var files = 0
    private var folders = 0
    private var links = 0
    private var copies = 0
    private var skipped = 0
    private val skippedNames = ArrayList<String>()
    private val buffer = ByteArray(64 * 1024)

    fun run(): Unpacked {
        Files.createDirectories(top)
        var entries = 0
        while (true) {
            val entry = tar.next() ?: break
            if (++entries > maxEntries) throw UnsafeImageException("more than $maxEntries entries")
            unpack(entry)
        }
        return Unpacked(files, folders, links, copies, skippedNames, skipped)
    }

    private fun unpack(entry: TarEntry) {
        val names = namesOf(entry.name)
        if (names.isEmpty()) return // The top folder itself.
        find(names) // A bad place is refused, also for an entry that is left out.
        when (entry.kind) {
            TarKind.File -> { writeFile(entry, place(names)); files++ }
            TarKind.Folder -> { makeFolder(place(names), entry.mode); folders++ }
            TarKind.SymbolicLink -> { makeLink(place(names), entry.target); links++ }
            TarKind.HardLink -> if (copyOf(entry, names)) copies++ else skip(names)
            TarKind.Other -> skip(names)
        }
    }

    private fun skip(names: List<String>) {
        if (skipped++ < ImageUnpacker.MAX_SKIPPED_NAMES) skippedNames += names.joinToString("/")
    }

    private fun namesOf(raw: String): List<String> {
        if (raw.startsWith("/")) throw UnsafeImageException("absolute name: $raw")
        if ('\u0000' in raw) throw UnsafeImageException("a name with a zero byte")
        val names = ArrayList<String>()
        for (part in raw.split('/')) when (part) {
            "", "." -> Unit
            ".." -> if (names.removeLastOrNull() == null) throw UnsafeImageException("leads out of the folder: $raw")
            else -> names += part
        }
        return names
    }

    /** The path of an entry. Its folders are made on the way and none of them may be a link. */
    private fun place(names: List<String>): Path = find(names) { Files.createDirectory(it) } ?: throw UnsafeImageException("leads through a file: ${names.joinToString("/")}")

    /** Null when a file stands where a folder is needed. */
    private fun find(names: List<String>, missing: (Path) -> Unit = {}): Path? {
        var at = top
        for (name in names.dropLast(1)) {
            at = at.child(name)
            val attributes = attributesOf(at)
            when {
                attributes == null -> missing(at)
                attributes.isSymbolicLink -> throw UnsafeImageException("leads through a link: ${names.joinToString("/")}")
                !attributes.isDirectory -> return null
            }
        }
        return at.child(names.last())
    }

    private fun Path.child(name: String): Path = try {
        resolve(name)
    } catch (_: InvalidPathException) {
        throw UnsafeImageException("a name that this system cannot store")
    }

    private fun writeFile(entry: TarEntry, at: Path) {
        reserve(entry.size)
        Files.deleteIfExists(at)
        Files.newOutputStream(at, CREATE_NEW, WRITE).use { out ->
            while (true) {
                val n = tar.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
            }
        }
        at.allow(entry.mode or OWNER_READ_WRITE)
    }

    private fun makeFolder(at: Path, mode: Int) {
        val attributes = attributesOf(at)
        if (attributes != null && !attributes.isDirectory) Files.delete(at)
        if (attributes?.isDirectory != true) Files.createDirectory(at)
        at.allow(mode or OWNER_ALL)
    }

    private fun makeLink(at: Path, target: String) {
        if (target.isEmpty() || '\u0000' in target) throw UnsafeImageException("a link without a usable target")
        Files.deleteIfExists(at)
        try {
            Files.createSymbolicLink(at, at.fileSystem.getPath(target))
        } catch (_: InvalidPathException) {
            throw UnsafeImageException("a link target that this system cannot store")
        }
    }

    /** False when there is nothing to copy: the original is a folder, or was left out itself. */
    private fun copyOf(entry: TarEntry, names: List<String>): Boolean {
        val source = namesOf(entry.target)
        if (source.isEmpty()) return false
        val from = find(source) ?: return false
        val attributes = attributesOf(from) ?: return false
        if (attributes.isDirectory) return false
        if (source == names) return true
        val at = place(names)
        reserve(if (attributes.isRegularFile) attributes.size() else 0)
        Files.deleteIfExists(at)
        Files.copy(from, at, COPY_ATTRIBUTES, NOFOLLOW_LINKS)
        return true
    }

    private fun reserve(bytes: Long) {
        if (bytes > maxBytes - written) throw UnsafeImageException("larger than $maxBytes bytes")
        written += bytes
    }
}

private const val OWNER_ALL = 448 // 0700
private const val OWNER_READ_WRITE = 384 // 0600

private fun attributesOf(path: Path): BasicFileAttributes? = try {
    Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
} catch (_: NoSuchFileException) {
    null
}

/** Only the nine plain bits: special ones (setuid and so on) are never given. */
private fun Path.allow(mode: Int) {
    Files.setPosixFilePermissions(this, PosixFilePermission.entries.filterTo(HashSet()) { mode and (256 shr it.ordinal) != 0 })
}
