package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.sandbox.SandboxProcess
import com.shlok.ezer.core.workspace.SandboxError
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundJobsTest {
    private class Pipe : InputStream() {
        private val chunks = LinkedBlockingQueue<ByteArray>()
        private var now = ByteArray(0)
        private var at = 0
        fun say(bytes: ByteArray) = chunks.put(bytes)
        fun end() = chunks.put(ByteArray(0))
        override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xFF }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (at == now.size) { now = chunks.take(); at = 0; if (now.isEmpty()) { end(); return -1 } }
            val n = minOf(len, now.size - at)
            now.copyInto(b, off, at, at + n); at += n
            return n
        }
    }

    private class Fake(private val obeys: Boolean = true) : SandboxProcess {
        val out = Pipe(); val err = Pipe(); val code = CompletableFuture<Int>(); val closed = AtomicInteger()
        override val stdin = ByteArrayOutputStream()
        override val stdout: InputStream = out
        override val stderr: InputStream = err
        fun finish(with: Int) { code.complete(with); out.end(); err.end() }
        override fun awaitExit(timeoutMs: Long): Int? = runCatching { code.get(timeoutMs, TimeUnit.MILLISECONDS) }.getOrNull()
        override fun close() { closed.incrementAndGet(); if (obeys) finish(143) }
    }

    private suspend fun until(what: () -> Boolean) = withTimeout(10_000) { while (!what()) delay(5) }
    private fun BackgroundJobs.isOver(id: String) = view(id).state != BackgroundJobs.State.Running
    private suspend fun BackgroundJobs.go() = start("cmd", listOf("sh"), null)

    @Test fun bothOutputsArriveAndTheEndIsKnown() = runBlocking {
        val p = Fake(); val jobs = BackgroundJobs { _, _, _ -> p }
        val id = jobs.go()
        assertEquals("job1", id)
        p.out.say("one ".toByteArray())
        assertEquals("one ", jobs.output(id, 0, 100, 5000).text)
        p.err.say("two".toByteArray())
        val second = jobs.output(id, 4, 100, 5000)
        assertEquals("two", second.text); assertEquals(7L, second.next); assertFalse(second.closed)
        p.finish(3)
        until { jobs.isOver(id) }
        val v = jobs.view(id)
        assertEquals(BackgroundJobs.State.Exited, v.state); assertEquals(3, v.exitCode); assertFalse(v.hitTimeLimit)
        assertTrue(jobs.output(id, 7, 10, 30_000).closed)
        assertEquals(BackgroundJobs.State.Exited, jobs.stop(id).state)
    }

    @Test fun aCharacterIsNeverCutBetweenTheTwoOutputs() = runBlocking {
        val p = Fake(); val jobs = BackgroundJobs { _, _, _ -> p }
        val id = jobs.go()
        val smile = "😀".toByteArray()
        p.out.say(smile.copyOf(2)); delay(50)
        p.err.say("mid".toByteArray()); until { jobs.view(id).outputBytes == 3L }
        p.out.say(smile.copyOfRange(2, 4)); until { jobs.view(id).outputBytes == 7L }
        assertEquals("mid😀", jobs.output(id, 0, 100, 0).text)
        p.out.say(byteArrayOf(0xE2.toByte())); p.finish(0); until { jobs.isOver(id) }
        assertEquals("mid😀\uFFFD", jobs.output(id, 0, 100, 0).text)
    }

    @Test fun onlyFourRunAtOnceAlsoWhileTheyStillOpen() = runBlocking {
        val gate = CompletableDeferred<Unit>(); val made = ArrayList<Fake>()
        val jobs = BackgroundJobs { _, _, _ -> gate.await(); Fake().also { made += it } }
        val starting = List(4) { async { jobs.go() } }
        delay(50)
        assertEquals("too_many_jobs", assertThrows(SandboxError::class.java) { runBlocking { jobs.go() } }.code)
        gate.complete(Unit)
        assertEquals(setOf("job1", "job2", "job3", "job4"), starting.map { it.await() }.toSet())
        assertEquals(BackgroundJobs.State.Stopped, jobs.stop("job2").state)
        assertEquals("job5", jobs.go())
        jobs.stopAll()
        until { jobs.all().all { it.state != BackgroundJobs.State.Running } }
    }

    @Test fun aFailedStartFreesItsPlace() = runBlocking {
        var broken = true
        val jobs = BackgroundJobs(maxRunning = 1) { _, _, _ -> if (broken) error("no") else Fake() }
        repeat(3) { assertThrows(IllegalStateException::class.java) { runBlocking { jobs.go() } } }
        broken = false
        assertEquals("job1", jobs.go())
    }

    @Test fun nothingOutlivesTheTask() = runBlocking {
        val gate = CompletableDeferred<Unit>(); val late = Fake(); val first = Fake()
        var n = 0
        val jobs = BackgroundJobs { _, _, _ -> if (n++ == 0) first else { gate.await(); late } }
        jobs.go()
        val starting = async { runCatching { jobs.go() } }
        delay(50)
        jobs.stopAll()
        gate.complete(Unit)
        assertTrue(starting.await().exceptionOrNull() is CancellationException)
        until { first.closed.get() > 0 && late.closed.get() > 0 }
        assertThrows(CancellationException::class.java) { runBlocking { jobs.go() } }
        Unit
    }

    @Test fun aJobThatIgnoresTheStopStillCountsAsRunning() = runBlocking {
        val p = Fake(obeys = false); val jobs = BackgroundJobs { _, _, _ -> p }
        val id = jobs.go()
        assertEquals(BackgroundJobs.State.Running, jobs.stop(id).state)
        p.finish(0); until { jobs.isOver(id) }
        assertEquals(BackgroundJobs.State.Stopped, jobs.view(id).state)
    }

    @Test fun aJobThatRanIntoItsTimeLimitSaysSo() = runBlocking {
        val clock = AtomicLong(); val p = Fake()
        val jobs = BackgroundJobs(maxSeconds = 10, nowMs = clock::get) { _, _, max -> assertEquals(10, max); p }
        val id = jobs.go()
        clock.set(10_000); p.finish(137); until { jobs.isOver(id) }
        assertTrue(jobs.view(id).hitTimeLimit)
        assertEquals(10_000L, jobs.view(id).runMs)
    }

    @Test fun waitingCanBeCancelledAndEndsByItself() = runBlocking {
        val jobs = BackgroundJobs { _, _, _ -> Fake() }
        val id = jobs.go()
        assertEquals("", jobs.output(id, 0, 100, 60).text)
        val waiting = async { jobs.output(id, 0, 100, 30_000) }
        delay(50); waiting.cancel()
        withTimeout(2000) { waiting.join() }
        assertEquals("job_not_found", assertThrows(SandboxError::class.java) { jobs.view("job9") }.code)
        jobs.stopAll()
    }

    @Test fun aProcessWithoutAnExitCodeEndsWithItsOutput() = runBlocking {
        val p = Fake()
        val silent = object : SandboxProcess by p { override fun awaitExit(timeoutMs: Long): Int? = null }
        val jobs = BackgroundJobs { _, _, _ -> silent }
        val id = jobs.go(); p.out.end(); p.err.end(); until { jobs.isOver(id) }
        assertNull(jobs.view(id).exitCode)
    }

    @Test fun outputKeepsOnlyTheLastPartAndSaysWhatIsGone() {
        val out = JobOutput(keep = 10)
        out.add("0123456789".toByteArray()); out.add("abcde".toByteArray())
        val piece = out.read(2, 6)
        assertEquals("56789a", piece.text); assertEquals(3L, piece.skipped); assertEquals(11L, piece.next); assertTrue(piece.more)
        assertEquals("bcde", out.read(11, 100).text)
        assertEquals(0L, out.read(11, 100).skipped)
        assertEquals("", out.read(99, 100).text)
        out.add(ByteArray(25) { 'z'.code.toByte() })
        assertEquals("z".repeat(10), out.read(0, 100).text)
        assertEquals(40L, out.size)
    }

    @Test fun readingInAnySmallStepsGivesTheSameText() {
        val text = "aä€😀b\n".repeat(40)
        val out = JobOutput(); out.add(text.toByteArray()); out.close()
        for (limit in 1..9) {
            val all = StringBuilder(); var at = 0L
            while (true) { val p = out.read(at, limit); all.append(p.text); at = p.next; if (!p.more) break }
            assertEquals("limit $limit", text, all.toString())
        }
        val cut = JobOutput(); cut.add("a€".toByteArray().copyOf(3))
        assertEquals("a", cut.read(0, 100).text); assertEquals(1L, cut.read(0, 100).next)
        assertEquals("", cut.read(1, 100).text)
        cut.close()
        assertEquals("a\uFFFD", cut.read(0, 100).text)
    }
}
