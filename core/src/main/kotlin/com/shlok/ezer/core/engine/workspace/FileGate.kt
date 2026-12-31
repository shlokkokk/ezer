package com.shlok.ezer.core.engine.workspace

import com.shlok.ezer.core.workspace.FdStat
import com.shlok.ezer.core.workspace.FdSys
import com.shlok.ezer.core.workspace.OpenHow
import com.shlok.ezer.core.workspace.SandboxError
import java.io.File
import java.util.UUID

/**
 * The only way to files in a workspace. Scripts there can change every name at any moment, so nothing follows a link,
 * and a file is checked on its open handle before one byte of it is read, written or cut.
 */
class FileGate(internal val sys: FdSys, private val freshName: () -> String = { UUID.randomUUID().toString() }) {

    fun openRead(root: File, rel: String, under: String? = null): CheckedFile = open(root, rel, under, OpenHow.READ)

    fun createNew(root: File, rel: String, under: String? = null): CheckedFile = open(root, rel, under, OpenHow.CREATE_NEW)

    fun openWrite(root: File, rel: String, append: Boolean): CheckedFile =
        open(root, rel, null, if (append) OpenHow.APPEND else OpenHow.WRITE)

    /** Creates [name] in [dir], or `name (2)` and so on up to [max] when it is taken. */
    fun createNumbered(root: File, dir: String, name: String, max: Int = 999): Pair<String, CheckedFile> {
        val names = segments(dir)
        if (segments(name) != listOf(name)) throw Refusals.outside()
        val folder = CheckedFolder.open(sys, root, names, create = true)
        return folder.orClose {
            mustBe(dir)
            for (n in 1..max) {
                val free = numbered(name, n)
                try {
                    return free to CheckedFile.open(this, free, OpenHow.CREATE_NEW)
                } catch (e: SandboxError) {
                    if (e.code != FILE_EXISTS) throw e
                }
            }
            throw Refusals.allNumbersTaken()
        }
    }

    fun delete(root: File, rel: String, under: String? = null) = openRead(root, rel, under).use { it.delete() }

    fun mkdirs(root: File, rel: String) = CheckedFolder.open(sys, root, segments(rel), create = true).close()

    /** The names in a folder. A missing one, and a file in its place, count as empty. */
    fun list(root: File, rel: String): List<String> =
        unlessMissing { CheckedFolder.open(sys, root, segments(rel), create = false).use { sys.list(it.fd) } }.orEmpty()

    /** Puts a complete file in place in one step. Whatever fails before that leaves the old one as it was. */
    fun replace(root: File, rel: String, bytes: ByteArray, mode: Int = DEFAULT_MODE) = inFolderOf(root, rel) { folder, name ->
        val file = CheckedFile.open(folder, NEW_PREFIX + freshName(), OpenHow.CREATE_NEW)
        try {
            file.write(bytes)
            file.moveOver(name, mode)
        } catch (e: Throwable) {
            runCatching { file.delete() }
            throw e
        } finally {
            file.close()
        }
    }

    /** Puts a link in place in one step. Only the sandbox itself follows it. */
    fun symlink(root: File, rel: String, target: String) = inFolderOf(root, rel) { folder, name ->
        if (sys.readlink(folder.fd, name) == target) return@inFolderOf
        val fresh = LINK_PREFIX + freshName()
        sys.symlink(folder.fd, fresh, target)
        try {
            sys.rename(folder.fd, fresh, name)
        } catch (e: Throwable) {
            runCatching { folder.removeEntry(fresh) }
            throw e
        }
    }

    /** Removes an entry and everything below it, links as links. A missing one is fine. */
    fun deleteTree(root: File, rel: String) {
        val names = segments(rel)
        if (names.isEmpty()) throw Refusals.outside()
        unlessMissing {
            CheckedFolder.open(sys, root, names.dropLast(1), create = false).use { TreeRemoval.remove(it, names.last()) }
        }
    }

    private fun open(root: File, rel: String, under: String?, how: OpenHow): CheckedFile {
        val names = segments(rel)
        if (names.isEmpty()) throw Refusals.notAFile()
        if (under != null && names.dropLast(1) != segments(under)) throw Refusals.outside()
        val folder = CheckedFolder.open(sys, root, names.dropLast(1), create = how != OpenHow.READ)
        return folder.orClose {
            if (under != null) mustBe(under)
            CheckedFile.open(this, names.last(), how)
        }
    }

    /** An empty [dir] would mean "directly in the root" and is refused: it is more likely a mistake of the caller. */
    private fun CheckedFolder.mustBe(dir: String) {
        val names = segments(dir)
        if (names.isEmpty() || !isAt(names)) throw Refusals.outside()
    }

    /** For calls that swap an entry by renaming: opens its folder and refuses to put anything over a folder. */
    private inline fun inFolderOf(root: File, rel: String, swap: (CheckedFolder, String) -> Unit) {
        val names = segments(rel)
        if (names.isEmpty()) throw Refusals.outside()
        CheckedFolder.open(sys, root, names.dropLast(1), create = true).use { folder ->
            if (folder.entry(names.last())?.kind == FdStat.Kind.DIR) throw Refusals.notAFile()
            swap(folder, names.last())
        }
    }

    private inline fun <T> unlessMissing(block: () -> T): T? = try {
        block()
    } catch (e: SandboxError) {
        if (e.code == FILE_NOT_FOUND) null else throw e
    }

    companion object {
        const val FILE_NOT_FOUND = "file_not_found"
        const val FILE_EXISTS = "file_exists"
        const val NOT_A_FILE = "not_a_file"
        const val LINKED_FILE = "linked_file"
        const val OUTSIDE = "path_outside_workspace"

        private const val DEFAULT_MODE = 420 // 0644
        private const val NEW_PREFIX = ".ezer-new-"
        private const val LINK_PREFIX = ".ezer-link-"

        /** The parts of a path below a root. `..` is refused even where it would stay inside. */
        fun segments(rel: String): List<String> {
            val parts = rel.split('/').filter { it.isNotEmpty() && it != "." }
            if (NUL in rel || ".." in parts) throw Refusals.badPath()
            return parts
        }

        /** `a.pdf` becomes `a (2).pdf`; a dot at the start is part of the name. */
        fun numbered(name: String, n: Int): String {
            if (n <= 1) return name
            val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
            return "${name.substring(0, dot)} ($n)${name.substring(dot)}"
        }
    }
}
