package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ModelError
import okio.BufferedSource
import okio.ByteString.Companion.encodeUtf8
import java.io.IOException
import java.net.SocketTimeoutException

/** A service that only sends signs of life for twice the read timeout has given up on the reply. Zero means wait for ever. */
internal class Silence(private val limitMs: Long, private val clock: () -> Long) {
    private var heard = clock()

    fun ended() { heard = clock() }

    fun check() {
        if (limitMs > 0 && clock() - heard >= limitMs) throw ModelError.Network(SocketTimeoutException("timeout"))
    }
}

/** Server-sent events: only their data. Lines may end with LF, CR LF or CR, also mixed. [lost] names a failed read. */
internal class StreamEvents(private val source: BufferedSource, private val silence: Silence, private val moved: () -> Unit, private val lost: (IOException) -> ModelError) {
    private var afterCr = false
    private var first = true

    /** Gives each event that has data to [take] until it says true. */
    fun forEach(take: (String) -> Boolean) {
        val data = StringBuilder()
        var hasData = false
        while (true) {
            val line = try { line() } catch (e: IOException) { throw lost(e) }
            if (line.isNullOrEmpty()) {
                if (hasData && data.isNotBlank()) {
                    silence.ended()
                    if (take(data.toString())) return
                }
                if (line == null) return
                data.setLength(0)
                hasData = false
            } else if (line == "data" || line.startsWith("data:")) {
                if (hasData) data.append('\n')
                hasData = true
                data.append(line.drop(5).removePrefix(" "))
                if (data.length > MAX_EVENT) tooLarge()
            }
            silence.check()
        }
    }

    /** Only whole lines are decoded, so a letter of several bytes is never split. */
    private fun line(): String? {
        if (afterCr) {
            afterCr = false
            if (source.request(1) && source.buffer[0] == LF) source.skip(1)
        }
        val end = lineEnd()
        if (end < 0 && source.exhausted()) return null
        val text = if (end < 0) source.readUtf8() else source.readUtf8(end)
        if (end >= 0) afterCr = source.readByte() == CR
        return if (first) text.removePrefix("\uFEFF").also { first = false } else text
    }

    private fun lineEnd(): Long {
        var from = 0L
        while (true) {
            val end = source.buffer.indexOfElement(ENDS, from)
            if (end >= 0) return end
            from = source.buffer.size
            if (from > MAX_EVENT) tooLarge()
            if (!source.request(from + 1)) return -1
            moved()
        }
    }

    private fun tooLarge(): Nothing = throw ModelError.BadResponse("An event of the stream is too large")

    private companion object {
        const val MAX_EVENT = 16L shl 20
        const val LF = '\n'.code.toByte()
        const val CR = '\r'.code.toByte()
        val ENDS = "\r\n".encodeUtf8()
    }
}
