package com.shlok.ezer.cap.web

import java.io.ByteArrayOutputStream
import java.util.Base64

internal object DataUrl {
    
    const val TOO_LARGE = WebDownloads.TOO_LARGE
    const val BAD = "bad_data_url"

    
    private const val INITIAL_CAPACITY = 65_536
    
    private const val PLAIN_CHUNK = 8_192

    sealed interface Content {
        data class Ok(val mime: String?, val bytes: ByteArray) : Content

        
        data class Failed(val mime: String?, val error: String) : Content
    }

    fun decode(url: String, maxBytes: Long): Content {
        val comma = url.indexOf(',')
        val header = if (comma < 0) "" else url.substring(0, comma)
        val meta = header.dropWhile { it != ':' }.drop(1)
        val mime = meta.substringBefore(';').ifBlank { null }
        val base64 = header.endsWith(";base64", true)
        val payloadLength = if (comma < 0) 0L else (url.length - comma - 1).toLong()
        val limit = if (base64) maxBytes * 4 / 3 + 8 else maxBytes * 3
        if (payloadLength > limit) return Content.Failed(mime, TOO_LARGE)
        val bytes = try {
            if (base64) {
                Base64.getDecoder().decode(if (comma < 0) "" else url.substring(comma + 1))
            } else {
                decodePayload(url, if (comma < 0) url.length else comma + 1, url.length, maxBytes)
            }
        } catch (_: TooLarge) {
            return Content.Failed(mime, TOO_LARGE)
        } catch (_: Exception) {
            return Content.Failed(mime, BAD)
        }
        if (bytes.size > maxBytes) return Content.Failed(mime, TOO_LARGE)
        return Content.Ok(mime, bytes)
    }

    
    private class TooLarge : Exception()

    
    private fun decodePayload(url: String, from: Int, to: Int, maxBytes: Long): ByteArray {
        fun hex(c: Char) = when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + 10
            in 'A'..'F' -> c - 'A' + 10
            else -> -1
        }
        val out = ByteArrayOutputStream(minOf(to - from, INITIAL_CAPACITY))
        fun check() {
            if (out.size().toLong() > maxBytes) throw TooLarge()
        }
        fun write(bytes: ByteArray) {
            out.write(bytes)
            check()
        }
        var start = from
        while (start < to) {
            if (url[start] != '%') {
                val end = url.indexOf('%', start).let { if (it < 0 || it > to) to else it }
                var i = start
                while (i < end) {
                    var j = minOf(end, i + PLAIN_CHUNK)
                    if (j < end && Character.isHighSurrogate(url[j - 1]) && Character.isLowSurrogate(url[j])) j++
                    write(url.substring(i, j).toByteArray(Charsets.UTF_8))
                    i = j
                }
                start = end
            } else {
                require(start + 2 < to) { "incomplete percent escape" }
                val high = hex(url[start + 1])
                val low = hex(url[start + 2])
                require(high >= 0 && low >= 0) { "invalid percent escape" }
                write(byteArrayOf(((high shl 4) or low).toByte()))
                start += 3
            }
        }
        return out.toByteArray()
    }
}
