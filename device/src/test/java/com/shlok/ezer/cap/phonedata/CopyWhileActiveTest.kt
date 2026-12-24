package com.shlok.ezer.cap.phonedata

import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CopyWhileActiveTest {
    @Test fun copiesEverything() = runBlocking {
        val bytes = ByteArray(50_000) { it.toByte() }
        val out = ByteArrayOutputStream()
        assertEquals(50_000L, bytes.inputStream().copyWhileActive(out))
        assertArrayEquals(bytes, out.toByteArray())
    }

    @Test fun stopEndsARecordingThatWouldGoOn() = runBlocking {
        val endless = object : InputStream() {
            override fun read() = 0
            override fun read(b: ByteArray, off: Int, len: Int): Int { Thread.sleep(5); return len }
        }
        val out = ByteArrayOutputStream()
        val copy = launch(Dispatchers.IO) { endless.copyWhileActive(out) }
        withTimeout(5_000) { while (out.size() == 0) delay(5) }
        withTimeout(2_000) { copy.cancelAndJoin() }
        assertTrue(copy.isCancelled)
    }
}
