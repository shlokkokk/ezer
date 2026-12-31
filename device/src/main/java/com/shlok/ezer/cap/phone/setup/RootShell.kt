package com.shlok.ezer.cap.phone.setup

import com.shlok.ezer.cap.drainBounded
import com.shlok.ezer.cap.onDaemonThread
import com.shlok.ezer.core.device.shell.SuAnswer
import com.shlok.ezer.core.engine.device.SuProbeHelper
import java.io.File
import java.io.InputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

object RootShell {
    
    fun su(): String? = SuProbeHelper.find(System.getenv("PATH")) { runCatching { File(it).exists() }.getOrDefault(false) }

    
    fun ask(uid: Int, timeoutMs: Long): SuAnswer? {
        val su = su() ?: return null
        val args = if (uid == 0) SuProbeHelper.rootArgs(su, "id") else SuProbeHelper.shellArgs(su, "id")
        val p = runCatching { start(args) }.getOrElse { return SuAnswer.Denied }
        val out = collect(p.inputStream)
        val exited = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        if (!exited) p.destroyForcibly()
        val text = runCatching { out.get(1, TimeUnit.SECONDS) }.getOrDefault("")
        return SuProbeHelper.answer(text, timedOut = !exited, expectUid = uid)
    }

    
    fun start(args: List<String>): Process = ProcessBuilder(args).redirectErrorStream(true).start()

    
    fun readUid(p: Process, timeoutMs: Long): Int? {
        val f = onDaemonThread(THREAD) {
            val r = p.inputStream.bufferedReader()
            generateSequence { runCatching { r.readLine() }.getOrNull() }.firstNotNullOfOrNull(SuProbeHelper::uid)
        }
        return f.get(timeoutMs, TimeUnit.MILLISECONDS)
    }

    
    fun collect(stream: InputStream, max: Int = 16 * 1024): CompletableFuture<String> = onDaemonThread(THREAD) {
        String(drainBounded(stream, max).first, Charsets.UTF_8)
    }

    private const val THREAD = "ezer-su"
}
