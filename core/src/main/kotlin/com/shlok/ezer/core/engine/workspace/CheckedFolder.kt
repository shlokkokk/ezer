package com.shlok.ezer.core.engine.workspace

import com.shlok.ezer.core.workspace.FdStat
import com.shlok.ezer.core.workspace.FdSys
import com.shlok.ezer.core.workspace.FdSysException
import com.shlok.ezer.core.workspace.OpenFd
import java.io.Closeable
import java.io.File

/** An open folder that was reached step by step without a link and really lies inside the root. */
internal class CheckedFolder private constructor(
    val sys: FdSys,
    val fd: OpenFd,
    private val rootPlace: String,
) : Closeable {

    /** Where the folder is now. Someone may have moved it out of the root after it was opened. */
    fun place(): String = fd.realPath().also { if (!it.isAtOrBelow(rootPlace)) throw Refusals.outside() }

    /** Is this the folder [names] below the root, and not one with the same name elsewhere? */
    fun isAt(names: List<String>): Boolean = place() == (listOf(rootPlace) + names).joinToString("/")

    /** Opens one folder below. Errors of the file system come as they are, see [Refusals.onFolder]. */
    fun child(name: String, create: Boolean): CheckedFolder {
        val below = CheckedFolder(sys, sys.openDir(fd, name, create), rootPlace)
        return below.orClose { place(); this }
    }

    fun entry(name: String): FdStat? = sys.lstat(fd, name)

    /** Removes [name] only while it is still the file described by [own]. */
    fun removeOwn(name: String, own: FdStat) {
        val now = entry(name) ?: return
        if (now.kind == FdStat.Kind.FILE && now.dev == own.dev && now.ino == own.ino) removeEntry(name)
    }

    /** Removes a file, a link or an empty folder. Already gone is fine. */
    fun removeEntry(name: String) {
        try {
            sys.remove(fd, name)
        } catch (e: FdSysException) {
            if (e.kind != FdSysException.Kind.NOT_FOUND) throw e
        }
    }

    /** Makes a rename survive a power loss. Not every file system can do this for a folder, so it may fail. */
    fun flush() {
        runCatching { fd.channel().force(true) }
    }

    override fun close() {
        runCatching { fd.close() }
    }

    companion object {
        /** Walks from [root] down to [names]. Each folder is opened from the handle of the one above. */
        fun open(sys: FdSys, root: File, names: List<String>, create: Boolean): CheckedFolder {
            var at = Refusals.onFolder { openRoot(sys, root, create) }
            for (name in names) at = at.use { Refusals.onFolder { it.child(name, create) } }
            return at
        }

        private fun openRoot(sys: FdSys, root: File, create: Boolean): CheckedFolder {
            val fd = try {
                sys.openRoot(root)
            } catch (e: FdSysException) {
                if (!create || e.kind != FdSysException.Kind.NOT_FOUND) throw e
                root.mkdirs()
                sys.openRoot(root)
            }
            return fd.orClose { CheckedFolder(sys, fd, fd.realPath()) }
        }
    }
}

/** Runs [block], and closes the receiver when it fails. */
internal inline fun <C : Closeable, T> C.orClose(block: C.() -> T): T = try {
    block()
} catch (e: Throwable) {
    runCatching { close() }
    throw e
}
