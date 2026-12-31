package com.shlok.ezer.core.engine.workspace

import com.shlok.ezer.core.workspace.FdStat
import com.shlok.ezer.core.workspace.FdSys
import com.shlok.ezer.core.workspace.FdSysException
import com.shlok.ezer.core.workspace.FdSysException.Kind
import com.shlok.ezer.core.workspace.OpenFd
import com.shlok.ezer.core.workspace.OpenHow
import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.OpenOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.APPEND
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermission

/**
 * File access for tests on a computer. Java has no handles for folders, so a folder is remembered by its real path.
 * It refuses the same things as the one of the phone, but does not hold against someone who swaps folders meanwhile.
 */
object JvmFdSys : FdSys {
    private class Handle(val path: Path, private val file: FileChannel?, private val opened: FdStat) : OpenFd {
        private var folder: FileChannel? = null

        override fun realPath(): String = path.toFile().invariantSeparatorsPath
        override fun stat(): FdStat = if (file == null) opened else opened.copy(size = file.size())
        override fun channel(): FileChannel = file ?: folder ?: FileChannel.open(path, READ).also { folder = it }
        override fun truncate(size: Long) { channel().truncate(size) }
        override fun close() {
            file?.close()
            folder?.close()
        }
    }

    override fun openRoot(path: File): OpenFd = folder(path.toPath())

    override fun openDir(dir: OpenFd, name: String, create: Boolean): OpenFd {
        val path = dir / name
        // What stands in the way, or that nothing was made, shows when it is opened.
        if (create) runCatching { Files.createDirectory(path) }
        return folder(path)
    }

    private fun folder(path: Path): OpenFd {
        val stat = statOf(path) ?: refuse(Kind.NOT_FOUND)
        when (stat.kind) {
            FdStat.Kind.DIR -> return Handle(path.toRealPath(), null, stat)
            FdStat.Kind.LINK -> refuse(Kind.LINK)
            else -> refuse(Kind.NOT_DIR)
        }
    }

    override fun openFile(dir: OpenFd, name: String, how: OpenHow): OpenFd {
        val path = dir / name
        // Opening a pipe would wait for the other side, so the kind is asked first.
        if (how != OpenHow.CREATE_NEW) when (statOf(path)?.kind) {
            null, FdStat.Kind.FILE -> Unit
            FdStat.Kind.LINK -> refuse(Kind.LINK)
            else -> refuse(Kind.NOT_FILE)
        }
        val options: Set<OpenOption> = when (how) {
            OpenHow.READ -> setOf(READ)
            OpenHow.CREATE_NEW -> setOf(WRITE, CREATE_NEW)
            OpenHow.WRITE -> setOf(WRITE, CREATE)
            OpenHow.APPEND -> setOf(WRITE, CREATE, APPEND)
        }
        val channel = mapped { FileChannel.open(path, options + NOFOLLOW_LINKS) }
        return channel.orClose { Handle(path.toRealPath(), channel, statOf(path) ?: refuse(Kind.NOT_FOUND)) }
    }

    override fun lstat(dir: OpenFd, name: String): FdStat? = statOf(dir / name)

    override fun readlink(dir: OpenFd, name: String): String? = runCatching { Files.readSymbolicLink(dir / name).toString() }.getOrNull()

    override fun list(dir: OpenFd): List<String> = Files.newDirectoryStream(dir.path).use { all -> all.map { it.fileName.toString() } }

    override fun remove(dir: OpenFd, name: String) = mapped { Files.delete(dir / name) }

    override fun rename(dir: OpenFd, from: String, to: String) {
        mapped { Files.move(dir / from, dir / to, ATOMIC_MOVE, REPLACE_EXISTING) }
    }

    override fun symlink(dir: OpenFd, name: String, target: String) {
        mapped { Files.createSymbolicLink(dir / name, Paths.get(target)) }
    }

    override fun chmod(fd: OpenFd, mode: Int) = setMode(fd.path, mode)

    override fun chmodAt(dir: OpenFd, name: String, mode: Int) = setMode(dir / name, mode)

    private val OpenFd.path: Path get() = (this as Handle).path

    private operator fun OpenFd.div(name: String): Path = path.resolve(name)

    private fun refuse(kind: Kind): Nothing = throw FdSysException(kind)

    private inline fun <T> mapped(step: () -> T): T = try {
        step()
    } catch (e: NoSuchFileException) {
        throw FdSysException(Kind.NOT_FOUND, e)
    } catch (e: FileAlreadyExistsException) {
        throw FdSysException(Kind.EXISTS, e)
    }

    /** Null also for a name that cannot exist here, such as one that is too long. The phone reports that as an error. */
    private fun statOf(path: Path): FdStat? {
        val basic = try {
            Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        } catch (_: IOException) {
            return null
        }
        val kind = when {
            basic.isSymbolicLink -> FdStat.Kind.LINK
            basic.isDirectory -> FdStat.Kind.DIR
            basic.isRegularFile -> FdStat.Kind.FILE
            else -> FdStat.Kind.OTHER
        }
        val unix = try {
            Files.readAttributes(path, "unix:nlink,dev,ino", NOFOLLOW_LINKS)
        } catch (_: NoSuchFileException) {
            return null
        } catch (_: UnsupportedOperationException) {
            emptyMap()
        }
        fun number(name: String, without: Long) = (unix[name] as? Number)?.toLong() ?: without
        return FdStat(kind, number("nlink", 1), basic.size(), number("dev", 0), number("ino", basic.creationTime().toMillis()))
    }

    private fun setMode(path: Path, mode: Int) {
        val bits = PosixFilePermission.entries.filterTo(mutableSetOf()) { mode shr (8 - it.ordinal) and 1 == 1 }
        try {
            Files.setPosixFilePermissions(path, bits)
        } catch (_: UnsupportedOperationException) {
            // Windows has no such modes.
        }
    }
}
