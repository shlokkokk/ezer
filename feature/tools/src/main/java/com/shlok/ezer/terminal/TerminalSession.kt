package com.shlok.ezer.terminal

import com.shlok.ezer.core.cap.sandbox.SandboxShell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class TerminalRingBuffer(private val cap: Int) {
    private val buf = ByteArray(cap)
    private var start = 0
    private var size = 0
    private var dropped = 0L

    @Synchronized
    fun append(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        if (bytes.size >= cap) {
            bytes.copyInto(buf, 0, bytes.size - cap)
            start = 0
            size = cap
            dropped += bytes.size.toLong() - cap
            return
        }
        val overflow = size + bytes.size - cap
        if (overflow > 0) {
            start = (start + overflow) % cap
            size -= overflow
            dropped += overflow
        }
        val end = (start + size) % cap
        val first = minOf(bytes.size, cap - end)
        bytes.copyInto(buf, end, 0, first)
        if (first < bytes.size) bytes.copyInto(buf, 0, first, bytes.size)
        size += bytes.size
    }

    /** How many bytes were ever added. */
    @Synchronized
    fun total(): Long = dropped + size

    /** What is kept, and [total] at the same moment. */
    @Synchronized
    fun snapshotAt(): Pair<ByteArray, Long> = snapshot() to total()

    @Synchronized
    fun snapshot(): ByteArray {
        val out = ByteArray(size)
        val first = minOf(size, cap - start)
        buf.copyInto(out, 0, start, start + first)
        if (first < size) buf.copyInto(out, first, 0, size - first)
        return out
    }

    
    @Synchronized
    fun droppedBytes(): Long = dropped
}

class TerminalSession internal constructor(
    val conversationId: String,
    val title: String?,
    
    val network: Boolean,
    private val shell: SandboxShell,
    scope: CoroutineScope,
) {
    enum class Phase { Running, Exited, Revoked, Closed }

    private val _phase = MutableStateFlow(Phase.Running)
    val phase: StateFlow<Phase> = _phase.asStateFlow()

    private val _exitCode = MutableStateFlow<Int?>(null)
    val exitCode: StateFlow<Int?> = _exitCode.asStateFlow()

    private val ring = TerminalRingBuffer(1 shl 20)
    private class Chunk(val bytes: ByteArray, val end: Long)

    private val fresh = MutableSharedFlow<Chunk>(extraBufferCapacity = 64)

    /** What was printed so far, then everything new: each byte once. Whoever collects slowly slows the program down, as in any terminal. */
    val output: Flow<ByteArray> = flow {
        var shown = -1L
        fresh.onSubscription { emit(Chunk(ByteArray(0), 0)) }.collect { chunk ->
            if (shown < 0) {
                val (bytes, end) = ring.snapshotAt()
                shown = end
                if (bytes.isNotEmpty()) emit(bytes)
            } else if (chunk.end > shown) {
                val new = minOf(chunk.end - shown, chunk.bytes.size.toLong()).toInt()
                shown = chunk.end
                emit(chunk.bytes.copyOfRange(chunk.bytes.size - new, chunk.bytes.size))
            }
        }
    }

    
    val history = ArrayDeque<String>()

    private val shellClosed = AtomicBoolean()
    
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "ezer-terminal-write").apply { isDaemon = true } }
    private val lifecycle = scope.launch {
        try {
            val revocations = launch {
                shell.revoked.collect { revoked ->
                    if (revoked) _phase.compareAndSet(Phase.Running, Phase.Revoked)
                }
            }
            val reader = launch(Dispatchers.IO) { drainOutput() }
            val code = shell.exited.await()
            _exitCode.value = code
            _phase.update {
                when {
                    it != Phase.Running -> it
                    shell.revoked.value -> Phase.Revoked
                    else -> Phase.Exited
                }
            }
            revocations.cancel()
            reader.join()
        } finally {
            releaseShell()
        }
    }

    private suspend fun drainOutput() {
        val buf = ByteArray(16 * 1024)
        try {
            shell.output.use { input ->
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    val chunk = buf.copyOf(n)
                    ring.append(chunk)
                    fresh.emit(Chunk(chunk, ring.total()))
                }
            }
        } catch (_: IOException) {
            // A closed pipe can race with exit, revocation or an explicit close.
        }
    }

    fun write(line: String) {
        if (line.isNotEmpty()) {
            history.addLast(line)
            while (history.size > 200) history.removeFirst()
        }
        writeBytes((line + "\n").toByteArray())
    }

    
    fun writeBytes(bytes: ByteArray) {
        runCatching { writer.execute { runCatching { shell.input.write(bytes); shell.input.flush() } } }
    }

    
    fun resize(cols: Int, rows: Int) {
        if (cols !in 1..1000 || rows !in 1..1000) return
        runCatching { shell.resize(cols, rows) }
    }

    
    fun snapshot(): ByteArray = ring.snapshot()

    fun droppedBytes(): Long = ring.droppedBytes()

    fun close() {
        _phase.value = Phase.Closed
        lifecycle.cancel()
        releaseShell()
    }

    private fun releaseShell() {
        if (shellClosed.compareAndSet(false, true)) {
            writer.shutdownNow()
            // Pipe cleanup can block. It must outlive cancellation of the session's coroutine.
            thread(isDaemon = true, name = "ezer-terminal-close") { runCatching { shell.close() } }
        }
    }
}
