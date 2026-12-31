package com.shlok.ezer.core.engine.workspace

import com.shlok.ezer.core.workspace.SandboxError
import org.junit.Assert.assertTrue
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

/** Everything below [this], with kind, mode and content, links not followed. */
internal fun File.snapshot(): Map<String, String> {
    val all = sortedMapOf<String, String>()
    fun add(file: File, name: String) {
        val path = file.toPath()
        if (Files.isSymbolicLink(path)) { all[name] = "-> ${Files.readSymbolicLink(path)}"; return }
        val mode = PosixFilePermissions.toString(Files.getPosixFilePermissions(path, NOFOLLOW_LINKS))
        when {
            file.isDirectory -> { all[name] = mode; file.list()!!.forEach { add(File(file, it), "$name/$it") } }
            file.isFile -> all[name] = "$mode ${file.length()} ${file.readBytes().contentHashCode()}"
            else -> all[name] = "$mode special"
        }
    }
    if (Files.exists(toPath(), NOFOLLOW_LINKS)) add(this, "")
    return all
}

internal fun link(at: File, to: File) { Files.createSymbolicLink(at.toPath(), to.toPath()) }

internal fun pipe(at: File) {
    val made = ProcessBuilder("mkfifo", at.path).start()
    assertTrue(made.waitFor(5, TimeUnit.SECONDS) && made.exitValue() == 0)
}

internal fun File.wipe() {
    if (!Files.isSymbolicLink(toPath())) listFiles()?.forEach { it.wipe() }
    delete()
}

/** What happened, in a form that two implementations can be compared by. */
internal fun outcome(block: () -> Any?): String = try {
    "ok " + block()
} catch (e: SandboxError) {
    "${e.code}|${e.message}|${e.recoverable}"
} catch (e: IOException) {
    "io"
} catch (e: IllegalArgumentException) {
    "bad argument"
}
