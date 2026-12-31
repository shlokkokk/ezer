package com.shlok.ezer.core.engine.workspace

import com.shlok.ezer.core.workspace.FdStat
import com.shlok.ezer.core.workspace.FdSysException
import java.io.IOException

/** Deletes a tree from its handles, while scripts may still change it. */
internal object TreeRemoval {
    private const val MAX_DEPTH = 257
    private const val OWNER_ONLY = 448 // 0700

    fun remove(folder: CheckedFolder, name: String, depth: Int = 1) {
        val entry = folder.entry(name) ?: return
        if (entry.kind == FdStat.Kind.DIR) {
            if (depth > MAX_DEPTH) throw IOException("directory tree too deep to delete")
            openToEmpty(folder, name)?.use { inside ->
                for (below in inside.sys.list(inside.fd)) remove(inside, below, depth + 1)
            }
        }
        folder.removeEntry(name)
    }

    /** Null when the folder is no folder any more: then only the entry itself goes. */
    private fun openToEmpty(folder: CheckedFolder, name: String): CheckedFolder? = try {
        val inside = try {
            folder.child(name, create = false)
        } catch (e: FdSysException) {
            throw e
        } catch (e: IOException) {
            // Without the right to read it there is no handle, so only here the mode is set by name.
            folder.sys.chmodAt(folder.fd, name, OWNER_ONLY)
            folder.child(name, create = false)
        }
        // Entries of a read-only folder cannot be removed. If this fails, the removal says so.
        runCatching { inside.sys.chmod(inside.fd, OWNER_ONLY) }
        inside
    } catch (e: FdSysException) {
        null
    }
}
