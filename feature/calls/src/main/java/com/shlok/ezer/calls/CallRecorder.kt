package com.shlok.ezer.calls

import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.core.engine.model.Pcm16
import android.content.Context
import android.os.SystemClock
import com.shlok.ezer.settings.KeyCipher
import com.shlok.ezer.settings.KeystoreKeyCipher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

internal class CallRecorder(private val recordings: CallRecordings, private val id: String,
                            private val callerRate: Int, private val assistantRate: Int) {
    private class Chunk(val assistant: Boolean, val atNs: Long, val pcm: ByteArray)

    private val pending = recordings.begin(id)
    private val startNs = SystemClock.elapsedRealtimeNanos()
    private val queue = Channel<Chunk>(QUEUE_CHUNKS)
    private val callerRaw = File(recordings.dir, "$id.caller.tmp")
    private val assistantRaw = File(recordings.dir, "$id.ai.tmp")

    
    fun caller(pcm: ByteArray, count: Int = pcm.size) {
        queue.trySend(Chunk(false, SystemClock.elapsedRealtimeNanos() - durationNs(count, callerRate), pcm.copyOf(count)))
    }

    
    fun assistant(pcm: ByteArray, count: Int, atNs: Long) {
        queue.trySend(Chunk(true, atNs, pcm.copyOf(count)))
    }

    
    suspend fun record() = withContext(Dispatchers.IO) {
        try {
            recordings.dir.mkdirs()
            Track(callerRaw, callerRate).use { callerOut ->
                Track(assistantRaw, assistantRate).use { assistantOut ->
                    for (c in queue) (if (c.assistant) assistantOut else callerOut).write(c.atNs - startNs, c.pcm)
                }
            }
            if (callerRaw.length() > 0 || assistantRaw.length() > 0) pending.save(callerRaw, callerRate, assistantRaw, assistantRate)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EzerLog.w(TAG, "call recording not saved", e)
        } finally {
            queue.cancel()
            callerRaw.delete()
            assistantRaw.delete()
        }
    }

    fun finish() { queue.close() }

    fun releaseRecording() = pending.close()

    
    private class Track(file: File, private val rate: Int) : Closeable {
        private val out = BufferedOutputStream(FileOutputStream(file), 64 * 1024)
        private var samples = 0L

        fun write(offsetNs: Long, pcm: ByteArray) {
            val at = (offsetNs.coerceAtLeast(0) * rate / 1_000_000_000L)
            if (at > samples) {
                val gap = ByteArray(minOf(at - samples, MAX_GAP_SAMPLES).toInt() * 2)
                out.write(gap)
                samples += gap.size / 2
            }
            out.write(pcm, 0, pcm.size and 1.inv())
            samples += pcm.size / 2
        }

        override fun close() = out.close()
    }

    private companion object {
        const val TAG = "EzerCallRecorder"
        
        const val QUEUE_CHUNKS = 2_000
        
        const val MAX_GAP_SAMPLES = 24_000L * 600

        fun durationNs(bytes: Int, rate: Int) = bytes / 2 * 1_000_000_000L / rate
    }
}

class CallRecordings(val dir: File, private val cipher: KeyCipher) {
    constructor(context: Context) : this(File(context.filesDir, "call-recordings"), KeystoreKeyCipher("ezer-call-recordings"))

    private val lock = Any()
    private val pending = mutableMapOf<String, Pending>()

    inner class Pending internal constructor(internal val id: String) : AutoCloseable {
        internal var deleted = false

        fun save(callerRaw: File, callerRate: Int, assistantRaw: File, assistantRate: Int) =
            this@CallRecordings.save(this, callerRaw, callerRate, assistantRaw, assistantRate)

        override fun close() {
            synchronized(lock) { if (pending[id] === this) pending.remove(id) }
        }
    }

    fun begin(id: String): Pending = synchronized(lock) {
        check(id !in pending)
        Pending(id).also { pending[id] = it }
    }

    private fun file(id: String) = File(dir, "$id.rec")

    fun exists(id: String) = file(id).isFile

    fun delete(id: String) {
        synchronized(lock) {
            pending[id]?.deleted = true
            file(id).delete()
        }
    }

    fun clear() {
        synchronized(lock) {
            pending.values.forEach { it.deleted = true }
            val inUse = pending.keys.flatMap { listOf("$it.caller.tmp", "$it.ai.tmp", "$it.rec.tmp") }.toSet()
            dir.listFiles()?.filterNot { it.name in inUse }?.forEach { it.delete() }
        }
    }

    
    fun prune(keep: Set<String>, evicted: Set<String> = emptySet()) {
        synchronized(lock) {
            evicted.forEach { pending[it]?.deleted = true }
            dir.listFiles { f -> f.name.endsWith(".rec") }?.forEach { if (it.name.removeSuffix(".rec") !in keep) it.delete() }
        }
    }

    
    private fun save(recording: Pending, callerRaw: File, callerRate: Int, assistantRaw: File, assistantRate: Int) {
        val id = recording.id
        val callerSamples = callerRaw.length() / 2
        val assistantSamples = assistantRaw.length() / 2
        val frames = maxOf(callerSamples * OUT_RATE / callerRate, assistantSamples * OUT_RATE / assistantRate)
        val tmp = File(dir, "$id.rec.tmp")
        try {
            writeEncrypted(tmp, frames, callerRaw, callerRate, assistantRaw, assistantRate)
            synchronized(lock) {
                if (!recording.deleted && pending[id] === recording) check(tmp.renameTo(file(id))) { "could not store recording" }
            }
        } finally {
            tmp.delete()
        }
    }

    private fun writeEncrypted(tmp: File, frames: Long, callerRaw: File, callerRate: Int, assistantRaw: File, assistantRate: Int) {
        ChunkedOutput(FileOutputStream(tmp), cipher).use { out ->
            out.write(wavHeader(frames))
            Resampler(callerRaw, callerRate).use { left ->
                Resampler(assistantRaw, assistantRate).use { right ->
                    val buf = ByteArray(4 * 4096)
                    var n = 0
                    for (i in 0 until frames) {
                        val l = left.at(i); val r = right.at(i)
                        buf[n++] = l.toByte(); buf[n++] = (l shr 8).toByte()
                        buf[n++] = r.toByte(); buf[n++] = (r shr 8).toByte()
                        if (n == buf.size) { out.write(buf); n = 0 }
                    }
                    if (n > 0) out.write(buf.copyOf(n))
                }
            }
        }
    }

    
    fun decryptTo(id: String, target: File): File? {
        val source = file(id).takeIf { it.isFile } ?: return null
        DataInputStream(BufferedInputStream(FileInputStream(source))).use { input ->
            FileOutputStream(target).use { out ->
                while (true) {
                    val size = try { input.readInt() } catch (_: EOFException) { break }
                    val block = ByteArray(size).also { input.readFully(it) }
                    out.write(cipher.decrypt(block))
                }
            }
        }
        return target
    }

    
    private class Resampler(file: File, private val rate: Int) : Closeable {
        private val input: InputStream = BufferedInputStream(FileInputStream(file), 64 * 1024)
        private var index = -1L
        private var prev = 0
        private var cur = 0
        private var ended = false

        private fun next() {
            prev = cur
            index++
            if (ended) { cur = 0; return }
            val lo = input.read(); val hi = input.read()
            if (lo < 0 || hi < 0) { ended = true; cur = 0 } else cur = (hi shl 8 or lo).toShort().toInt()
        }

        fun at(frame: Long): Int {
            val pos = frame * rate
            val whole = pos / OUT_RATE
            while (index < whole + 1) next()
            val frac = (pos % OUT_RATE).toInt()
            return prev + (cur - prev) * frac / OUT_RATE
        }

        override fun close() = input.close()
    }

    
    private class ChunkedOutput(stream: OutputStream, private val cipher: KeyCipher) : AutoCloseable {
        private val out = DataOutputStream(BufferedOutputStream(stream))
        private val pending = java.io.ByteArrayOutputStream(BLOCK)

        fun write(bytes: ByteArray) {
            var offset = 0
            while (offset < bytes.size) {
                val take = minOf(BLOCK - pending.size(), bytes.size - offset)
                pending.write(bytes, offset, take)
                offset += take
                if (pending.size() == BLOCK) flushBlock()
            }
        }

        private fun flushBlock() {
            if (pending.size() == 0) return
            val sealed = cipher.encrypt(pending.toByteArray())
            out.writeInt(sealed.size)
            out.write(sealed)
            pending.reset()
        }

        override fun close() {
            out.use { flushBlock() }
        }
    }

    companion object {
        const val OUT_RATE = 16_000
        private const val BLOCK = 256 * 1024

        
        /** The readable copy of the recording that is playing. Deleted when it ends, and at the next start in case Ezer was closed. */
        fun playbackCopy(context: android.content.Context): File = File(context.cacheDir, "call-recording-play.wav")

        fun cleanupTemp(dir: File) {
            dir.listFiles { f -> f.name.endsWith(".tmp") }?.forEach { it.delete() }
        }

        
        internal fun wavHeader(frames: Long): ByteArray = Pcm16.wavHeader((frames * 4).toInt(), OUT_RATE, 2)
    }
}
