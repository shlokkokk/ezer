package com.shlok.ezer.core.engine.workspace

import com.shlok.ezer.core.workspace.FdStat
import com.shlok.ezer.core.workspace.FdSys
import com.shlok.ezer.core.workspace.FdSysException
import com.shlok.ezer.core.workspace.FdSysException.Kind
import com.shlok.ezer.core.workspace.OpenFd
import com.shlok.ezer.core.workspace.OpenHow
import org.junit.Assume.assumeTrue
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.OpenOption
import java.nio.file.Path
import java.nio.file.SecureDirectoryStream
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions

/**
 * Real handles of the Linux kernel, used by number through `/proc/self/fd` as on the phone. A folder that is moved or
 * swapped after opening behaves here exactly as there, which [JvmFdSys] cannot do. For one thread.
 * [before] runs before every step, so a test can act as the attacker at any moment.
 */
class KernelFdSys(var before: (step: String, name: String) -> Unit = { _, _ -> }) : FdSys {
    private val owned = HashSet<Int>()
    private val live = HashSet<Any>()
    val openHandles: Int get() = live.size

    init { assumeTrue("needs Linux", File("/proc/self/fd").isDirectory) }

    private inner class Fd(val numbers: Set<Int>, val stream: SecureDirectoryStream<Path>?, val file: FileChannel?, val pipe: Pair<String, FdStat>? = null) : OpenFd {
        init { owned += numbers; live += this }
        val proc: Path get() { check(this in live) { "Already closed" }; return Path.of("/proc/self/fd/${numbers.first()}") }

        override fun realPath(): String { before("realPath", ""); return pipe?.first ?: Files.readSymbolicLink(proc).toString() }
        override fun stat(): FdStat { before("stat", ""); return pipe?.second ?: statOf(proc, follow = true)!! }
        override fun channel(): FileChannel = file ?: throw IOException("no channel")
        override fun truncate(size: Long) { before("truncate", ""); file!!.truncate(size) }
        override fun close() {
            if (!live.remove(this)) return
            owned -= numbers
            (file ?: stream as Closeable?)?.close()
        }
    }

    private fun proc(dir: OpenFd) = (dir as Fd).proc
    private fun at(dir: OpenFd, name: String) = proc(dir).resolve(name)

    /** The open files of this process that mean the file at [key] and belong to no other handle. */
    private fun numbersOf(key: FdStat): Set<Int> = File("/proc/self/fd").list()!!.map { it.toInt() }.filter { n ->
        n !in owned && runCatching { statOf(Path.of("/proc/self/fd/$n"), follow = true) }.getOrNull().let { it?.ino == key.ino && it.dev == key.dev }
    }.toSet().also { check(it.isNotEmpty()) { "no handle found" } }

    @Suppress("UNCHECKED_CAST")
    private fun folder(path: Path, open: () -> Any): OpenFd {
        val stat = statOf(path) ?: throw FdSysException(Kind.NOT_FOUND)
        if (stat.kind == FdStat.Kind.LINK) throw FdSysException(Kind.LINK)
        if (stat.kind != FdStat.Kind.DIR) throw FdSysException(Kind.NOT_DIR)
        val stream = open() as SecureDirectoryStream<Path>
        return Fd(numbersOf(stat), stream, null)
    }

    override fun openRoot(path: File): OpenFd {
        before("openRoot", path.name)
        return folder(path.toPath()) { Files.newDirectoryStream(path.toPath()) }
    }

    override fun openDir(dir: OpenFd, name: String, create: Boolean): OpenFd {
        before("openDir", name)
        val path = at(dir, name)
        if (create) try {
            Files.createDirectory(path, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
        } catch (_: FileAlreadyExistsException) {
        }
        return folder(path) { (dir as Fd).stream!!.newDirectoryStream(Path.of(name), NOFOLLOW_LINKS) }
    }

    override fun openFile(dir: OpenFd, name: String, how: OpenHow): OpenFd {
        before("openFile", name)
        val path = at(dir, name)
        val there = statOf(path)
        if (how != OpenHow.CREATE_NEW && there != null) when (there.kind) {
            FdStat.Kind.LINK -> throw FdSysException(Kind.LINK)
            FdStat.Kind.DIR ->
                if (how == OpenHow.READ) return folder(path) { (dir as Fd).stream!!.newDirectoryStream(Path.of(name), NOFOLLOW_LINKS) }
                else throw FdSysException(Kind.NOT_FILE)
            FdStat.Kind.OTHER ->
                if (how == OpenHow.READ) return Fd(emptySet(), null, null, "${Files.readSymbolicLink(proc(dir))}/$name" to there)
                else throw FdSysException(Kind.NOT_FILE)
            FdStat.Kind.FILE -> Unit
        }
        val options: Set<OpenOption> = NOFOLLOW + when (how) {
            OpenHow.READ -> setOf(StandardOpenOption.READ)
            OpenHow.CREATE_NEW -> setOf(StandardOpenOption.WRITE, StandardOpenOption.CREATE_NEW)
            OpenHow.WRITE -> setOf(StandardOpenOption.WRITE, StandardOpenOption.CREATE)
            OpenHow.APPEND -> setOf(StandardOpenOption.WRITE, StandardOpenOption.CREATE, StandardOpenOption.APPEND)
        }
        val channel = mapped { FileChannel.open(path, options, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))) }
        return Fd(numbersOf(statOf(path)!!), null, channel)
    }

    override fun lstat(dir: OpenFd, name: String): FdStat? { before("lstat", name); return statOf(at(dir, name)) }
    override fun readlink(dir: OpenFd, name: String): String? {
        before("readlink", name)
        return runCatching { Files.readSymbolicLink(at(dir, name)).toString() }.getOrNull()
    }
    override fun list(dir: OpenFd): List<String> {
        before("list", "")
        return Files.newDirectoryStream(proc(dir)).use { all -> all.map { it.fileName.toString() } }
    }
    override fun remove(dir: OpenFd, name: String) { before("remove", name); mapped { Files.delete(at(dir, name)) } }
    override fun rename(dir: OpenFd, from: String, to: String) { before("rename", to); mapped { Files.move(at(dir, from), at(dir, to), ATOMIC_MOVE) } }
    override fun symlink(dir: OpenFd, name: String, target: String) { before("symlink", name); mapped { Files.createSymbolicLink(at(dir, name), Path.of(target)) } }
    override fun chmod(fd: OpenFd, mode: Int) { before("chmod", ""); setMode(proc(fd), mode) }
    override fun chmodAt(dir: OpenFd, name: String, mode: Int) { before("chmodAt", name); setMode(at(dir, name), mode) }

    private fun setMode(path: Path, mode: Int) { Files.setAttribute(path, "unix:mode", mode) }

    private fun <T> mapped(step: () -> T): T = try {
        step()
    } catch (e: NoSuchFileException) {
        throw FdSysException(Kind.NOT_FOUND, e)
    } catch (e: FileAlreadyExistsException) {
        throw FdSysException(Kind.EXISTS, e)
    }

    private fun statOf(path: Path, follow: Boolean = false): FdStat? = try {
        val all = Files.readAttributes(path, "unix:mode,nlink,size,dev,ino", *(if (follow) emptyArray() else arrayOf(NOFOLLOW_LINKS)))
        fun number(name: String) = (all.getValue(name) as Number).toLong()
        val kind = when (number("mode").toInt() and 0xF000) {
            0x8000 -> FdStat.Kind.FILE
            0x4000 -> FdStat.Kind.DIR
            0xA000 -> FdStat.Kind.LINK
            else -> FdStat.Kind.OTHER
        }
        FdStat(kind, number("nlink"), number("size"), number("dev"), number("ino"))
    } catch (_: NoSuchFileException) {
        null
    }

    private companion object {
        val NOFOLLOW: Set<OpenOption> = setOf(NOFOLLOW_LINKS)
    }
}
