package com.shlok.ezer.core.engine.mcpclient

import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

/** A program in the sandbox. Every message is one line, and whatever else the program prints is ignored. */
class StdioMcpEndpoint private constructor(
    serverId: String,
    timeoutSec: Int,
    private val program: McpStdioProcess,
) : McpLink(serverId, timeoutSec) {
    override val headers = HeaderBook()
    private val waiters = Waiters()
    private val outbox = LinkedBlockingQueue<Letter>(MAX_WAITING_LINES)

    private class Letter(val line: ByteArray, val trip: Trip) {
        val written = CompletableDeferred<Unit>()
    }

    /** Threads of their own: reading and writing a pipe block without end and cannot be cancelled. */
    private fun start() {
        worker("in") { readAnswers() }
        worker("errors") { program.stderr.drain() }
        worker("out") { writeLetters() }
    }

    private fun worker(name: String, work: () -> Unit) = thread(isDaemon = true, name = "mcp-$name") {
        try {
            work()
        } catch (e: Throwable) {
            // The pipe is gone. The reader or the writer has ended the link, and a thread must not take the app down with it.
        }
    }

    private fun writeLetters() {
        try {
            while (alive) outbox.take().write()
        } finally {
            end(broken = true)
        }
    }

    private fun Letter.write() {
        try {
            if (alive && trip.leave()) {
                program.stdin.write(line)
                program.stdin.flush()
                trip.arrived()
            }
            written.complete(Unit)
        } catch (e: IOException) {
            written.completeExceptionally(e)
            throw e
        }
    }

    private fun readAnswers() {
        try {
            val lines = LineReader(program.stdout)
            while (alive) {
                val line = lines.next() ?: return
                if (line.cut) {
                    waiters.unreadable(ID.find(line.text)?.groupValues?.get(1), McpTooLargeException())
                    continue
                }
                received(line.text).forEach { if (RpcMessages.isQuestion(it)) question(it) else waiters.answered(it) }
            }
        } finally {
            end(broken = true)
        }
    }

    override suspend fun exchange(id: Long, method: String, text: String, headers: Map<String, String>, trip: Trip): JsonObject =
        waiters.exchange(id) { write(text, trip) }

    override suspend fun send(text: String, headers: Map<String, String>) = write(text, Trip())

    private suspend fun write(text: String, trip: Trip) {
        val letter = Letter((text + "\n").toByteArray(), trip)
        if (!outbox.offer(letter)) throw IOException("the program does not read its input")
        // The end may have emptied the box just before this letter was in it.
        if (!alive) throw IOException("the program has ended")
        letter.written.await()
    }

    /** A line that is not fully written blocks everything after it. */
    override fun unanswered(trip: Trip) {
        if (!trip.delivered) end(broken = true)
    }

    override fun release(broken: Boolean) {
        waiters.endAll()
        generateSequence(outbox::poll).forEach { it.written.completeExceptionally(IOException("the program has ended")) }
        // Wakes the writer when it waits for work.
        outbox.offer(Letter(ByteArray(0), Trip()))
        try {
            program.close()
        } catch (e: Exception) {
            // It is gone already.
        }
    }

    companion object {
        private const val MAX_WAITING_LINES = 256
        /** The number stands at the start of an answer in practice. */
        private val ID = Regex("^\\s*\\{(?:\\s*\"jsonrpc\"\\s*:\\s*\"2\\.0\"\\s*,)?\\s*\"id\"\\s*:\\s*\"?(\\d+)")

        private fun InputStream.drain() {
            val part = ByteArray(8 * 1024)
            while (read(part) >= 0) { /* only so that the program can go on */ }
        }

        suspend fun connect(
            serverId: String,
            command: List<String>,
            launcher: McpStdioLauncher,
            workspace: String,
            environment: Map<String, String> = emptyMap(),
            timeoutSec: Int = 60,
            clientName: String = "Ezer",
            clientVersion: String = "1",
            protocolVersion: String = "2025-03-26",
        ): Result<StdioMcpEndpoint> {
            require(timeoutSec in 1..3600) { "timeoutSec must be 1..3600" }
            if (command.isEmpty()) return Result.failure(McpClientException("the stdio command is empty"))
            val program = try {
                launcher.launch(workspace, command, environment)
            } catch (e: Exception) {
                if (e.isCancel()) throw e
                return Result.failure(e)
            }
            return StdioMcpEndpoint(serverId, timeoutSec, program).opened(clientName, clientVersion, protocolVersion) { start() }
        }
    }
}

/** Reads lines without ever holding more than [max] characters. The rest of a longer line is skipped. */
internal class LineReader(input: InputStream, private val max: Int = 4 * 1024 * 1024) {
    class Line(val text: String, val cut: Boolean)

    private val input = input.reader()
    private val part = CharArray(8 * 1024)
    private var at = 0
    private var end = 0

    fun next(): Line? {
        val line = StringBuilder()
        var length = 0L
        while (true) {
            if (at == end) {
                at = 0
                end = input.read(part).coerceAtLeast(0)
                if (end == 0) return if (length == 0L) null else done(line, length)
            }
            var stop = at
            while (stop < end && part[stop] != '\n') stop++
            // Of a line that is too long only the start is of use.
            if (length <= max) line.append(part, at, (stop - at).coerceAtMost(max + 1 - line.length))
            length += stop - at
            val complete = stop < end
            at = if (complete) stop + 1 else end
            if (complete) return done(line, length)
            if (length > max && line.length > HEAD) line.apply { setLength(HEAD) }.trimToSize()
        }
    }

    private fun done(line: StringBuilder, length: Long) = Line(line.toString().removeSuffix("\r"), length > max)

    private companion object {
        const val HEAD = 200
    }
}
