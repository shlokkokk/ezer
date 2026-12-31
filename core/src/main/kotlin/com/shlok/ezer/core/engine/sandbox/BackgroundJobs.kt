package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.sandbox.SandboxProcess
import com.shlok.ezer.core.workspace.SandboxError
import java.io.InputStream
import kotlin.concurrent.thread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** The commands of one task that go on in the background. None of them outlives the task. */
internal class BackgroundJobs(
    private val maxRunning: Int = 4,
    private val maxSeconds: Int = 3600,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
    private val open: suspend (argv: List<String>, cwd: String?, maxSeconds: Int) -> SandboxProcess,
) {
    enum class State(val wire: String) { Running("running"), Stopped("stopped"), Exited("exited") }

    class View(val id: String, val command: String, val state: State, val exitCode: Int?, val runMs: Long, val outputBytes: Long, val hitTimeLimit: Boolean)

    private val lock = Any()
    private val jobs = LinkedHashMap<String, Job>()
    private var opening = 0
    private var ended = false

    suspend fun start(command: String, argv: List<String>, cwd: String?): String {
        synchronized(lock) {
            if (ended) throw CancellationException("the task is over")
            if (opening + jobs.values.count { it.view().state == State.Running } >= maxRunning) {
                throw SandboxError("too_many_jobs", "At most $maxRunning background commands can run at once; stop one with job_stop first.", recoverable = true)
            }
            opening++
        }
        val process = try {
            open(argv, cwd, maxSeconds)
        } catch (e: Throwable) {
            synchronized(lock) { opening-- }
            throw e
        }
        val job = synchronized(lock) {
            opening--
            if (ended) null else Job("job${jobs.size + 1}", command, process).also { jobs[it.id] = it }
        }
        if (job == null) {
            runCatching { process.close() }
            throw CancellationException("the task is over")
        }
        job.follow()
        return job.id
    }

    fun all(): List<View> = synchronized(lock) { jobs.values.toList() }.map { it.view() }

    fun view(id: String): View = job(id).view()

    /** Waits up to [waitMs] for something new after [offset], or for the end. Cancelling ends the wait at once. */
    suspend fun output(id: String, offset: Long, limit: Int, waitMs: Long): JobOutput.Piece {
        val job = job(id)
        if (waitMs > 0) withTimeoutOrNull(waitMs) { while (!job.output.hasMoreThan(offset)) delay(LOOK_MS) }
        return job.output.read(offset, limit)
    }

    /** Ends the job and gives it a moment, so that the answer already says what became of it. */
    suspend fun stop(id: String): View {
        val job = job(id)
        job.stop()
        withTimeoutOrNull(STOP_WAIT_MS) { job.over.await() }
        return job.view()
    }

    /** At the end of the task. Does not wait. */
    fun stopAll() {
        val running = synchronized(lock) { ended = true; jobs.values.toList() }
        running.forEach { it.stop() }
    }

    private fun job(id: String): Job = synchronized(lock) { jobs[id] }
        ?: throw SandboxError("job_not_found", "There is no background command $id in this task; job_status without jobId lists them.", recoverable = true)

    private inner class Job(val id: String, private val command: String, private val process: SandboxProcess) {
        val output = JobOutput()
        val over = CompletableDeferred<Unit>()
        private val startedAt = nowMs()
        private var endedAt: Long? = null
        private var exitCode: Int? = null
        private var stopped = false

        @Synchronized fun view(): View {
            val runMs = (endedAt ?: nowMs()) - startedAt
            val state = if (endedAt == null) State.Running else if (stopped) State.Stopped else State.Exited
            return View(id, command, state, exitCode, runMs, output.size, !stopped && endedAt != null && maxSeconds > 0 && runMs >= maxSeconds * 1000L)
        }

        fun follow() {
            val readers = listOf(read("out", process.stdout), read("err", process.stderr))
            thread(isDaemon = true, name = "sandbox-$id-end") {
                readers.forEach { it.join() }
                val code = awaitCode()
                synchronized(this) { exitCode = code; endedAt = nowMs() }
                output.close()
                over.complete(Unit)
                runCatching { process.close() }
            }
        }

        fun stop() {
            synchronized(this) {
                if (endedAt != null) return
                stopped = true
            }
            // Closing may wait for the process, and the end of a task must not.
            thread(isDaemon = true, name = "sandbox-$id-stop") { runCatching { process.close() } }
        }

        /** A command may close its output and go on. A process that cannot tell its end counts as over here. */
        private fun awaitCode(): Int? {
            while (true) {
                val before = System.nanoTime()
                val code = runCatching { process.awaitExit(EXIT_LOOK_MS) }.getOrElse { return null }
                if (code != null) return code
                if (System.nanoTime() - before < EXIT_LOOK_MS * 500_000) return null
            }
        }

        private fun read(kind: String, from: InputStream) = thread(isDaemon = true, name = "sandbox-$id-$kind") {
            val buffer = ByteArray(8192)
            var held = 0
            try {
                while (true) {
                    val n = from.read(buffer, held, buffer.size - held)
                    if (n < 0) break
                    // Both outputs share one text, so a character is passed on whole or not yet.
                    val have = held + n
                    val whole = wholeCharacters(buffer, have)
                    output.add(buffer, whole)
                    buffer.copyInto(buffer, 0, whole, have)
                    held = have - whole
                }
            } catch (_: Exception) {
                // A closed or broken pipe is the end of the output.
            }
            output.add(buffer, held)
        }
    }

    private companion object {
        const val LOOK_MS = 50L
        const val STOP_WAIT_MS = 2000L
        const val EXIT_LOOK_MS = 1000L
    }
}

/** How many of the first [count] bytes can be shown without cutting the last character. */
internal fun wholeCharacters(bytes: ByteArray, count: Int): Int {
    var start = count - 1
    while (start >= 0 && count - start < 4 && bytes[start].toInt() and 0xC0 == 0x80) start--
    if (start < 0) return count
    val first = bytes[start].toInt() and 0xFF
    val length = if (first >= 0xF0) 4 else if (first >= 0xE0) 3 else if (first >= 0xC0) 2 else 1
    return if (start + length > count) start else count
}
