package com.shlok.ezer.core.engine.mcpclient

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** The server sent more than this client is willing to keep in memory. */
internal class McpTooLargeException : IOException("the answer is too large")

internal const val MAX_ANSWER_BYTES = 16 * 1024 * 1024

internal fun InputStream.readAtMost(max: Int): String {
    val out = ByteArrayOutputStream()
    val part = ByteArray(16 * 1024)
    while (true) {
        val n = read(part)
        if (n < 0) return out.toString(Charsets.UTF_8.name())
        if (out.size() + n > max) throw McpTooLargeException()
        out.write(part, 0, n)
    }
}

internal class ServerEvent(val name: String, val data: String)

/** Gives the events of a `text/event-stream` one by one, as soon as each is complete. [heard] runs for every line, also for comments. */
internal class EventReader(input: InputStream, private val maxBytes: Int = MAX_ANSWER_BYTES, private val heard: () -> Unit = {}) {
    private val input = BufferedInputStream(input)
    private var afterReturn = false
    private var first = true
    private var held = 0

    /** Null at the end of the stream. An event that is cut off by the end still counts when it has data. */
    fun next(): ServerEvent? {
        var name = ""
        val data = StringBuilder()
        var filled = false
        held = 0
        while (true) {
            val line = line() ?: return if (filled) ServerEvent(name, data.toString()) else null
            heard()
            if (line.isEmpty()) {
                if (filled) return ServerEvent(name, data.toString())
                name = ""
                held = 0
                continue
            }
            val field = line.substringBefore(':')
            val value = line.substringAfter(':', "").removePrefix(" ")
            when (field) {
                "event" -> name = value
                "data" -> {
                    if (filled) data.append('\n')
                    data.append(value)
                    filled = true
                }
            }
        }
    }

    /** A line ends with LF, CR or both. Waiting for the LF after a CR would hold back a finished event. */
    private fun line(): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            val skipped = b == LF && afterReturn
            afterReturn = b == CR
            when {
                skipped -> continue
                b < 0 -> return if (out.size() == 0) null else text(out)
                b == LF || b == CR -> return text(out)
            }
            if (++held > maxBytes) throw McpTooLargeException()
            out.write(b)
        }
    }

    private fun text(out: ByteArrayOutputStream): String {
        val line = out.toString(Charsets.UTF_8.name())
        return if (first) line.removePrefix("\uFEFF").also { first = false } else line
    }

    private companion object {
        const val LF = 10
        const val CR = 13
    }
}
