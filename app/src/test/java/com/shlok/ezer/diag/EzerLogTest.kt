package com.shlok.ezer.diag

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class EzerLogTest {
    private val files = Files.createTempDirectory("files").toFile()
    private val forwarded = mutableListOf<String>()

    @Before fun setUp() {
        EzerLog.clearForTest()
        EzerLog.logcat = { level, tag, msg, _ -> forwarded += "$level/$tag: $msg" }
    }

    @After fun tearDown() = EzerLog.clearForTest()

    
    @Test fun keepsTheNewestEntriesAndStillForwards() {
        repeat(EzerLog.CAPACITY + 10) { EzerLog.w("T", "#$it") }
        EzerLog.e("T", "bad", IllegalStateException("boom"))
        val recent = EzerLog.recent()
        assertEquals(EzerLog.CAPACITY, recent.size)
        assertTrue(recent.first(), recent.first().endsWith("W/T: #11"))
        assertTrue(recent.last(), recent.last().contains("E/T: bad | java.lang.IllegalStateException: boom"))
        assertEquals("E/T: bad", forwarded.last())
    }

    
    @Test fun flushWritesRecentAndInitKeepsThePreviousRun() {
        EzerLog.init(files)
        EzerLog.w("T", "before crash")
        EzerLog.flush()
        val logs = File(files, EzerLog.DIR)
        assertTrue(File(logs, EzerLog.RECENT).readText().contains("before crash"))
        EzerLog.init(files)
        assertTrue(File(logs, EzerLog.PREVIOUS).readText().contains("before crash"))
        assertTrue(EzerLog.files().any { it.name == EzerLog.PREVIOUS })
    }
}
