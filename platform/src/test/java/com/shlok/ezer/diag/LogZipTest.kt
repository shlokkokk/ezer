package com.shlok.ezer.diag

import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LogZipTest {
    @get:Rule val folder = TemporaryFolder()

    private fun entries(bytes: ByteArray) = ZipInputStream(bytes.inputStream()).use { zip ->
        generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes().toString(Charsets.UTF_8) }
    }

    @Test fun packsWhatIsThereAndMasksIt() {
        val log = folder.newFile("app.log").apply { writeText("token=abc123secret for me@example.com at 192.168.1.20:5555\n") }
        val crash = folder.newFile("17-crash.txt").apply { writeText("kind: crash\napi_key=abc123secret\n") }
        val out = ByteArrayOutputStream()
        LogZip.write(out, "all fine", listOf(log, folder.root.resolve("gone.log")), listOf(crash))
        val entries = entries(out.toByteArray())
        assertEquals(setOf("diagnostics.txt", "logs/app.log", "crash/17-crash.txt"), entries.keys)
        entries.values.forEach { text -> listOf("abc123secret", "me@example.com", "192.168.1.20").forEach { assertFalse(text, it in text) } }
    }

    /** The masking patterns must stay quick on the largest log, also on long lines without a break. */
    @Test fun aFullLogIsMaskedQuickly() {
        val line = "12-24 10:00:00.000 W/EzerTask: request failed | java.io.IOException: timeout after 30000 ms\n    at a.b.C.d(C.kt:10)\n"
        val log = folder.newFile("app.log").apply { writeText(line.repeat(9_000) + "a".repeat(50_000)) }
        val started = System.nanoTime()
        LogZip.write(ByteArrayOutputStream(), null, listOf(log), emptyList())
        val seconds = (System.nanoTime() - started) / 1e9
        assertTrue("took $seconds s", seconds < 20)
    }

    @Test fun extrasComeOnlyIntoTheFullLogAndCannotBreakIt() {
        val log = folder.newFile("app.log").apply { writeText("a line\n") }
        fun names(full: Boolean) = ByteArrayOutputStream().also { LogZip.write(it, null, listOf(log), emptyList(), full) }.let { entries(it.toByteArray()).keys }
        try {
            LogZip.extras = { LogZip.text(it, "tasks/one.txt", "x"); error("broken task") }
            assertEquals(setOf("logs/app.log", "tasks/one.txt"), names(full = true))
            assertEquals(setOf("logs/app.log"), names(full = false))
        } finally {
            LogZip.extras = null
        }
    }
}
