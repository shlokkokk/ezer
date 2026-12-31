package com.shlok.ezer.core.engine.search

import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.MediaType
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.UncheckedIOException
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.InterruptedIOException
import java.nio.charset.Charset

/** The text of one answer. Empty [text] means that only a browser can show the page. */
internal class PageContent private constructor(val title: String, val text: String, val links: List<String>, val cut: Boolean) {
    companion object {
        private const val MAX_BYTES = 3L * 1024 * 1024
        val HEADERS: Headers = Headers.headersOf(
            "User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
            "Accept", "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.5",
        )

        /** Null when the answer is no text. */
        fun read(answer: Response, address: HttpUrl, stopped: () -> Boolean): PageContent? {
            val type = answer.body?.contentType()
            val html = type == null || (type.type == "text" && type.subtype == "html") || type.subtype == "xhtml+xml"
            if (!html && !isText(type!!)) return null
            val source = answer.body?.source() ?: return PageContent("", "", emptyList(), false)
            val cut = source.request(MAX_BYTES + 1)
            val bytes = source.buffer.readByteArray(minOf(source.buffer.size, MAX_BYTES))
            val charset = type?.charset()
            return if (html) page(bytes, charset, address, cut, stopped) else PageContent("", whole(plain(bytes, charset).trim(), cut), emptyList(), cut)
        }

        private fun isText(type: MediaType): Boolean = type.type == "text" ||
            type.subtype == "json" || type.subtype == "xml" || type.subtype.endsWith("+json") || type.subtype.endsWith("+xml")

        private fun page(bytes: ByteArray, charset: Charset?, address: HttpUrl, cut: Boolean, stopped: () -> Boolean): PageContent {
            val document = try {
                Jsoup.parse(Stoppable(ByteArrayInputStream(bytes), stopped), charset?.name(), "$address")
            } catch (e: UncheckedIOException) {
                throw e.ioException()
            }
            val read = HtmlReader.read(document)
            return PageContent(document.title(), if (read.needsScripts) "" else whole(read.text, cut), read.links, cut)
        }

        private fun plain(bytes: ByteArray, charset: Charset?): String {
            val mark = MARKS.firstOrNull { (start, _) -> bytes.size >= start.size && start.indices.all { bytes[it] == start[it] } }
            val skip = mark?.first?.size ?: 0
            return String(bytes, skip, bytes.size - skip, mark?.second ?: charset ?: Charsets.UTF_8)
        }

        /** The limit counts bytes, so it can fall into the middle of a letter. */
        private fun whole(text: String, cut: Boolean): String = if (cut) text.trimEnd('\uFFFD').trimEnd() else text

        private val MARKS = listOf(
            byteArrayOf(-17, -69, -65) to Charsets.UTF_8,
            byteArrayOf(-2, -1) to Charsets.UTF_16BE,
            byteArrayOf(-1, -2) to Charsets.UTF_16LE,
        )
    }

    /** The parser reads in small steps. A page built to keep it busy ends here once nobody waits any more. */
    private class Stoppable(source: InputStream, private val stopped: () -> Boolean) : FilterInputStream(source) {
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (stopped()) throw InterruptedIOException("stopped")
            return super.read(b, off, minOf(len, STEP))
        }
    }
}

private const val STEP = 8_192
