package com.shlok.ezer.core.engine.model

/** Type and size of a picture, read from its first bytes. What a service says about them is often wrong. */
internal class PictureHead private constructor(val mime: String, val width: Int, val height: Int) {
    companion object {
        /** Null for anything but PNG, JPEG, WebP and GIF. A size that cannot be read is 0 x 0. */
        fun of(bytes: ByteArray): PictureHead? {
            val head = Head(bytes)
            val (mime, size) = when {
                head.has(0, "\u0089PNG\r\n\u001a\n") -> "image/png" to if (head.has(12, "IHDR")) head.size(16, 20, 4) else null
                head.has(0, "\u00FF\u00D8\u00FF") -> "image/jpeg" to jpeg(head)
                head.has(0, "RIFF") && head.has(8, "WEBP") -> "image/webp" to webp(head)
                head.has(0, "GIF87a") || head.has(0, "GIF89a") -> "image/gif" to head.little(6, 2)?.let { w -> head.little(8, 2)?.let { w to it } }
                else -> return null
            }
            val (width, height) = size?.takeIf { it.first > 0 && it.second > 0 } ?: (0 to 0)
            return PictureHead(mime, width, height)
        }

        private fun jpeg(head: Head): Pair<Int, Int>? {
            var at = 2
            while (true) {
                if (head.byte(at) != 0xFF) return null
                val mark = head.byte(at + 1) ?: return null
                when {
                    mark == 0xFF -> at++
                    mark == 0x01 || mark in 0xD0..0xD8 -> at += 2
                    // These four of the C-row are tables. All others hold the size.
                    mark in 0xC0..0xCF && mark != 0xC4 && mark != 0xC8 && mark != 0xCC -> return head.size(at + 7, at + 5, 2)
                    else -> at += 2 + (head.big(at + 2, 2)?.takeIf { it >= 2 } ?: return null)
                }
            }
        }

        private fun webp(head: Head): Pair<Int, Int>? = when {
            head.has(12, "VP8X") -> head.little(24, 3)?.let { w -> head.little(27, 3)?.let { w + 1 to it + 1 } }
            head.has(12, "VP8L") -> head.little(21, 4)?.let { (it and 0x3FFF) + 1 to ((it ushr 14) and 0x3FFF) + 1 }
            head.has(12, "VP8 ") -> head.little(26, 2)?.let { w -> head.little(28, 2)?.let { (w and 0x3FFF) to (it and 0x3FFF) } }
            else -> null
        }
    }

    private class Head(private val bytes: ByteArray) {
        fun byte(at: Int): Int? = bytes.getOrNull(at)?.let { it.toInt() and 0xFF }
        fun has(at: Int, text: String) = text.indices.all { byte(at + it) == text[it].code }
        fun big(at: Int, count: Int): Int? = (0 until count).fold(0) { all, n -> (all shl 8) or (byte(at + n) ?: return null) }
        fun little(at: Int, count: Int): Int? = (count - 1 downTo 0).fold(0) { all, n -> (all shl 8) or (byte(at + n) ?: return null) }
        fun size(widthAt: Int, heightAt: Int, count: Int): Pair<Int, Int>? = big(widthAt, count)?.let { w -> big(heightAt, count)?.let { w to it } }
    }
}
