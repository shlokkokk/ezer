package com.shlok.ezer.core.engine.mcpclient

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

internal class McpStdioLinkTest {
    /** A pipe with a limit, like the real one. Closing it wakes both sides. */
    private class Pipe(limit: Int = 64) {
        private val parts = LinkedBlockingQueue<ByteArray>(limit)
        @Volatile var closed = false
        /** The reader does not read any more. */
        @Volatile var stuck = false
        val out = object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()))
            override fun write(b: ByteArray, off: Int, len: Int) {
                var at = off
                while (at < off + len) {
                    val n = minOf(1024, off + len - at)
                    val part = b.copyOfRange(at, at + n)
                    while (!parts.offer(part, 5, java.util.concurrent.TimeUnit.MILLISECONDS)) if (closed) throw IOException("closed")
                    if (closed) throw IOException("closed")
                    at += n
                }
            }
            override fun close() { closed = true }
        }
        val input = object : InputStream() {
            private var now = ByteArrayInputStream(ByteArray(0))
            override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 255 }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                while (now.available() == 0) {
                    val next = if (stuck) null.also { Thread.sleep(5) } else parts.poll(5, java.util.concurrent.TimeUnit.MILLISECONDS)
                    if (next != null) now = ByteArrayInputStream(next) else if (closed) return -1
                }
                return now.read(b, off, len)
            }
        }
    }

    private class Program(private val reads: Boolean = true, var answer: Program.(Got) -> Unit = { reply(it) }) : McpStdioProcess {
        val toProgram = Pipe()
        val fromProgram = Pipe()
        val errors = Pipe()
        val closes = AtomicInteger()
        val got = CopyOnWriteArrayList<Got>()
        val calls get() = got.filter { it.asks == "tools/call" }
        override val stdin get() = toProgram.out
        override val stdout get() = fromProgram.input
        override val stderr get() = errors.input

        init {
            if (reads) thread(isDaemon = true) {
                toProgram.input.bufferedReader().forEachLine { line -> Got("", "", emptyMap(), line).let { got += it; runCatching { answer(it) } } }
            }
        }

        fun say(line: String) { fromProgram.out.write((line + "\n").toByteArray()) }
        fun reply(g: Got, result: String = when (g.asks) { "initialize" -> HELLO; "tools/list" -> ORDER; else -> """{"content":[{"type":"text","text":"done"}]}""" }) {
            if (g.id != null) say("""{"jsonrpc":"2.0","id":${g.id},"result":$result}""")
        }
        fun exit() { fromProgram.closed = true; toProgram.closed = true; errors.closed = true }
        override fun close() { closes.incrementAndGet(); exit() }
    }

    private suspend fun link(program: Program, seconds: Int = 5) =
        StdioMcpEndpoint.connect("shop", listOf("npx", "x y", "\$HOME;ls"), { _, argv, _ -> launched += argv; program }, "/w", timeoutSec = seconds)
    private val launched = CopyOnWriteArrayList<List<String>>()

    @Test fun theProgramGetsItsArgumentsAsTheyAreWithoutAShell() = runBlocking {
        val program = Program()
        link(program).getOrThrow().use { assertEquals("done", it.call("order", NO_ARGS).text) }
        assertEquals(listOf(listOf("npx", "x y", "\$HOME;ls")), launched.toList())
        assertEquals(1, program.closes.get())
    }

    @Test fun logTextAndQuestionsAreNoAnswers() = runBlocking {
        val program = Program { g ->
            say("Server started"); say(""); say("[1,2"); say("{\"level\":\"info\"}")
            if (g.id != null) say("""{"jsonrpc":"2.0","id":${g.id},"method":"ping"}""")
            reply(g)
        }
        link(program).getOrThrow().use { link ->
            assertEquals("done", link.call("order", NO_ARGS).text)
            eventually("ping is answered") { program.got.any { it.rpc?.get("result") == NO_ARGS } }
        }
    }

    @Test(timeout = 20_000) fun aProgramThatEndsDuringACallIsClosedOnceAndSaysThatItMayHaveRun() = runBlocking {
        val program = Program { g -> if (g.asks == "tools/call") exit() else reply(g) }
        val link = link(program, 60).getOrThrow()
        assertTrue(link.call("order", NO_ARGS).mayHaveRun)
        eventually("closed") { program.closes.get() == 1 }
        assertFalse(link.alive)
        link.close()
        assertEquals(1, program.closes.get())
        assertTrue(runCatching { link.rpc("tools/call", NO_ARGS) }.exceptionOrNull() is McpSessionLostException)
        assertEquals(1, program.calls.size)
    }

    @Test(timeout = 20_000) fun aProgramThatDoesNotReadCannotHoldACallOrACancel() = runBlocking {
        val program = Program()
        val link = link(program, 1).getOrThrow()
        program.toProgram.stuck = true
        val big = json("""{"text":"${"x".repeat(500_000)}"}""")
        val first = link.call("order", big)
        assertTrue(first.text, first.isError && first.mayHaveRun)
        assertFalse("a half written line blocks the link", link.alive)
        eventually("closed") { program.closes.get() == 1 }

        val stuck = Program()
        val other = link(stuck, 60).getOrThrow()
        stuck.toProgram.stuck = true
        val job = launch(Dispatchers.IO) { other.call("order", big) }
        Thread.sleep(300)
        withTimeout(3_000) { job.cancelAndJoin() }
        other.close()
        assertEquals(1, stuck.closes.get())
    }

    @Test(timeout = 20_000) fun aCallThatWasNeverWrittenDoesNotClaimThatItRan() = runBlocking {
        val program = Program()
        val link = link(program, 2).getOrThrow()
        program.toProgram.stuck = true
        val big = async(Dispatchers.IO) { link.call("order", json("""{"text":"${"x".repeat(500_000)}"}""")) }
        Thread.sleep(300)
        val behind = link.call("order", NO_ARGS)
        assertTrue(behind.isError)
        assertFalse(behind.text, behind.mayHaveRun)
        assertTrue(big.await().mayHaveRun)
    }

    @Test(timeout = 60_000) fun aLineThatIsTooLongFailsOnlyItsOwnCall() = runBlocking {
        val program = Program { g -> if (g.asks == "tools/call" && "big" in g.body) reply(g, "\"" + "x".repeat(5_000_000) + "\"") else reply(g) }
        link(program, 30).getOrThrow().use { link ->
            val big = link.call("order", json("""{"a":"big"}"""))
            assertTrue(big.text, big.mayHaveRun && "too large" in big.text)
            assertEquals("done", link.call("order", NO_ARGS).text)
        }
    }

    @Test(timeout = 20_000) fun anEndlessErrorOutputDoesNotBlockTheProgram() = runBlocking {
        val program = Program { g -> errors.out.write(ByteArray(200_000) { 'e'.code.toByte() }); reply(g) }
        link(program).getOrThrow().use { assertEquals("done", it.call("order", NO_ARGS).text) }
    }

    @Test(timeout = 20_000) fun closingWakesAllWaitingCalls() = runBlocking {
        val program = Program { if (it.asks != "tools/call") reply(it) }
        val link = link(program, 60).getOrThrow()
        val calls = List(4) { async(Dispatchers.IO) { link.call("order", NO_ARGS) } }
        eventually("all are out") { program.calls.size == 4 }
        link.close()
        assertTrue(withTimeout(5_000) { calls.awaitAll() }.all { it.mayHaveRun })
        assertEquals(1, program.closes.get())
    }

    @Test(timeout = 20_000) fun aCancelledOrLateCallIsAnnounced() = runBlocking {
        val program = Program { if (it.asks != "tools/call") reply(it) }
        link(program, 1).getOrThrow().use { link ->
            assertTrue(link.call("order", NO_ARGS).mayHaveRun)
            eventually("told") { program.got.count { it.asks == "notifications/cancelled" } == 1 }
            assertTrue("only this call was slow", link.alive)
            program.answer = { reply(it) }
            assertEquals("done", link.call("order", NO_ARGS).text)
        }
    }

    @Test(timeout = 20_000) fun aConnectThatFailsOrIsCancelledClosesTheProgram() = runBlocking {
        val silent = Program { }
        assertTrue(link(silent, 1).isFailure)
        assertEquals(1, silent.closes.get())
        assertFalse("the first message may not be cancelled", silent.got.any { it.asks == "notifications/cancelled" })
        val gone = Program { exit() }
        assertTrue(link(gone, 60).isFailure)
        // Here the reading thread closes it, right after it has woken the caller.
        eventually("closed") { gone.closes.get() > 0 }
        Thread.sleep(50)
        assertEquals(1, gone.closes.get())
        val slow = Program { }
        var result: Any? = null
        val job = launch(Dispatchers.IO) { result = link(slow, 60) }
        eventually("greeted") { slow.got.size == 1 }
        job.cancelAndJoin()
        assertNull(result)
        assertEquals(1, slow.closes.get())
        // It ends between the greeting and the lists.
        val short = Program { g -> if (g.asks == "initialize") { reply(g); exit() } }
        withTimeout(5_000) { assertTrue(link(short, 60).isFailure) }
    }

    @Test fun startingErrorsAreResultsButABadTimeIsThrown() {
        runBlocking {
            val error = StdioMcpEndpoint.connect("s", listOf("x"), { _, _, _ -> throw IOException("no sandbox") }, "/w").exceptionOrNull()
            assertEquals("no sandbox", error!!.message)
            assertTrue(StdioMcpEndpoint.connect("s", emptyList(), { _, _, _ -> error("not started") }, "/w").exceptionOrNull() is McpClientException)
        }
        for (seconds in listOf(0, 3601)) assertThrows(IllegalArgumentException::class.java) { runBlocking { link(Program(), seconds) } }
    }

    @Test fun linesAreReadInPiecesOfAnySize() {
        fun lines(text: String, max: Int) = LineReader(text.byteInputStream(), max).let { r -> generateSequence { r.next() }.map { it.text to it.cut }.toList() }
        assertEquals(listOf("a" to false, "" to false, "é€😀" to false, "end" to false), lines("a\r\n\né€😀\nend", 10))
        assertEquals(listOf("12345" to false, "123456" to true, "x" to false), lines("12345\n123456789\nx\n", 5))
        val long = "y".repeat(30_000)
        assertEquals(listOf(long to false, "z" to false), lines("$long\nz", 30_000))
        val cut = lines("$long\nz", 29_999)
        assertEquals(listOf(true, false), cut.map { it.second })
        assertEquals("z", cut[1].first)
        assertEquals(emptyList<Any>(), lines("", 5))
    }

    @Test fun aCommandLineIsSplitButNeverExpanded() {
        assertEquals(listOf("npx", "-y", "my pkg", "it's", "", "\$HOME", "a;b", "c\\d", "e\"f"), parseStdioCommand("npx -y \"my pkg\" 'it'\\''s' \"\" \$HOME a;b 'c\\d' \"e\\\"f\""))
        assertEquals(listOf("a\\"), parseStdioCommand("a\\"))
        assertEquals(emptyList<String>(), parseStdioCommand(" \t\n"))
        for (open in listOf("'a", "\"a", "a \"b\\\"")) assertThrows(McpClientException::class.java) { parseStdioCommand(open) }
    }
}
