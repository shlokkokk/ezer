package com.shlok.ezer.core.screen.vision

import com.shlok.ezer.core.model.Part
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelImageTest {
    @After fun reset() { ModelImage.installed = null }

    private val big = JvmTestImageOps.encode(3000, 1500) { x, y -> (x + y) % 256 }

    @Test fun callerWithoutEncoderStillGetsJpegFromInstalledOne() {
        ModelImage.installed = JvmTestImageOps
        val p = ModelImage.part(big, null, 7) as Part.Image
        assertEquals("image/jpeg", p.mime)
        assertEquals(1280 to 640, p.width to p.height)
        assertEquals(7, p.screenshotId)
    }

    @Test fun undecodableImageIsANoteNotRawBytes() {
        val cannotDecode = object : ImageOps by JvmTestImageOps {
            override fun toJpeg(img: ByteArray, maxSide: Int, quality: Int): ByteArray = throw IllegalArgumentException("not a decodable image")
        }
        val webp = "RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.ISO_8859_1)
        val heic = "\u0000\u0000\u0000\u0018ftypheic".toByteArray(Charsets.ISO_8859_1)
        for (img in listOf(webp, heic, ByteArray(16))) {
            for (ops in listOf(cannotDecode, null)) {
                ModelImage.installed = cannotDecode
                val p = ModelImage.part(img, ops)
                assertTrue("$p", p is Part.Text && "could not be decoded" in p.text)
            }
        }
    }
}
