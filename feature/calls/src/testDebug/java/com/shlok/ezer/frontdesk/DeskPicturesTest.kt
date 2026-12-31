package com.shlok.ezer.frontdesk

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.shlok.ezer.core.engine.remote.ExternalDesk
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Random

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class)
class DeskPicturesTest {
    /** Noise, which hardly gets smaller as a PNG. */
    private fun png(width: Int, height: Int): ByteArray {
        val random = Random(1)
        val pixels = IntArray(width * height) { random.nextInt() or (0xff shl 24) }
        return ByteArrayOutputStream().also { Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    @Test fun aSmallPictureComesAsItIs() {
        val bytes = png(20, 10)
        val chunk = DeskPictures.read("a.png", "image/png", bytes.size.toLong(), bytes.size) { bytes.inputStream() }
        assertArrayEquals(bytes, chunk.data)
        assertEquals("image/png", chunk.mime)
        assertFalse(chunk.smaller)
        assertEquals(null, chunk.nextOffset)
    }

    @Test fun aLargePictureComesAsASmallerCopyOfTheSameShape() {
        val bytes = png(2400, 1200)
        val max = 200 * 1024
        assertTrue(bytes.size > max)
        val chunk = DeskPictures.read("a.png", "image/png", bytes.size.toLong(), max) { bytes.inputStream() }
        assertTrue(chunk.smaller)
        assertTrue(chunk.data.size <= max)
        assertEquals("image/jpeg", chunk.mime)
        assertEquals(bytes.size.toLong(), chunk.size)
        val copy = BitmapFactory.decodeByteArray(chunk.data, 0, chunk.data.size)
        assertEquals(2, copy.width / copy.height)
        assertTrue(copy.width >= 200)
    }

    @Test fun aHugeFileThatIsNoPictureIsRefusedAndNeverReadWhole() {
        var read = 0L
        val endless = object : InputStream() {
            override fun read(): Int { read++; return 0 }
            override fun read(b: ByteArray, off: Int, len: Int): Int { b.fill(0, off, off + len); read += len; return len }
        }
        val failed = runCatching { DeskPictures.read("a.png", "image/png", null, 100_000) { endless } }.exceptionOrNull()
        assertTrue("$failed", failed is ExternalDesk.Refused)
        assertTrue("$read", read < 2_000_000)
    }
}
