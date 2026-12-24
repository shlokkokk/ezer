package com.shlok.ezer.cap.phone.shell

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import com.shlok.ezer.cap.phone.watch.ScreenColours
import com.shlok.ezer.diag.EzerLog
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * Lets Android's own `screenrecord` draw the main screen very small, measures each picture and forgets it.
 * It draws one only when something on the screen changed. Pages that forbid pictures of them come out black.
 */
internal object ShellColourWatch {
    private val running = AtomicReference<Process?>(null)

    fun open(seconds: Int, width: Int, height: Int): ParcelFileDescriptor? {
        if (width !in SIZES || height !in SIZES) return null
        val limit = seconds.coerceIn(1, MAX_SECONDS)
        return try {
            val process = ProcessBuilder("screenrecord", "--output-format=raw-frames", "--size", "${width}x$height", "--time-limit", "${limit.coerceAtMost(TOOL_SECONDS)}", "-")
                .redirectError(java.io.File("/dev/null")).start()
            running.getAndSet(process)?.destroy()
            val pipe = ParcelFileDescriptor.createPipe()
            // The tool refuses more than its own limit, and looks at it only when it writes a video. The end is kept here.
            thread(name = "ezer-colours-end", isDaemon = true) {
                if (!process.waitFor(limit.toLong(), TimeUnit.SECONDS)) process.destroy()
            }
            thread(name = "ezer-colours", isDaemon = true) { measure(process, pipe[1], width, height) }
            pipe[0]
        } catch (e: IOException) {
            EzerLog.w(TAG, "the colours of the screen cannot be watched", e)
            null
        }
    }

    private fun measure(process: Process, to: ParcelFileDescriptor, width: Int, height: Int) {
        try {
            ParcelFileDescriptor.AutoCloseOutputStream(to).use { out ->
                val frames = DataInputStream(process.inputStream.buffered())
                val rgb = ByteArray(width * height * 3)
                while (true) {
                    frames.readFully(rgb)
                    out.write((ScreenColours.of(SystemClock.uptimeMillis(), rgb).line() + "\n").toByteArray())
                }
            }
        } catch (_: EOFException) {
            // The time is up.
        } catch (_: IOException) {
            // The reader has seen enough.
        } finally {
            process.destroy()
            running.compareAndSet(process, null)
        }
    }

    private const val TAG = "EzerShell"
    private const val TOOL_SECONDS = 180
    private const val MAX_SECONDS = 20 * 60
    private val SIZES = 16..256
}
