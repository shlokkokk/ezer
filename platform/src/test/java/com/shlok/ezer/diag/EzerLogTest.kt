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
        EzerLog.background = { it.run() }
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

    private fun story(name: String = EzerLog.STORY) = File(File(files, EzerLog.DIR), name).readText()

    @Test fun theStoryGoesOnAcrossStartsAndHoldsNormalEventsToo() {
        EzerLog.i("App", "before the folder is known")
        EzerLog.init(files)
        EzerLog.i("App", "first start")
        EzerLog.init(files)
        EzerLog.w("App", "second start")
        val lines = story().trim().lines().map { it.substringAfter(' ').substringAfter(' ') }
        assertEquals(listOf("I/App: before the folder is known", "I/App: first start", "W/App: second start"), lines)
        assertEquals("normal events do not push warnings out", 1, EzerLog.recent().size)
    }

    @Test fun aFullStoryMovesAsideAndTheOldestGoes() {
        EzerLog.init(files)
        val long = "x".repeat(100_000)
        repeat(25) { EzerLog.i("App", "$it $long") }
        val sizes = listOf(EzerLog.STORY, EzerLog.STORY_OLD).map { File(File(files, EzerLog.DIR), it).length() }
        assertTrue("$sizes", sizes.all { it in 1..EzerLog.STORY_MAX })
        assertTrue(story().contains("App: 24 "))
        assertTrue(story(EzerLog.STORY_OLD).contains("App: 19 "))
        assertTrue("App: 0 " !in story(EzerLog.STORY_OLD))
    }

    @Test fun manyLinesAtATimeBecomeOneWriteAndNoneIsLost() {
        val waiting = mutableListOf<Runnable>()
        EzerLog.background = { waiting += it }
        EzerLog.init(files)
        repeat(500) { EzerLog.i("App", "#$it") }
        assertEquals(1, waiting.size)
        waiting.removeAt(0).run()
        assertEquals(500, story().trim().lines().size)
        EzerLog.i("App", "last words")
        EzerLog.flush()
        assertTrue("a crash writes at once", story().contains("last words"))
    }

    @Test fun detailIsWrittenOnlyInTestBuildsAndNotEvenMadeElsewhere() {
        EzerLog.init(files)
        EzerLog.d("T") { error("must not be asked for") }
        EzerLog.detailed = true
        EzerLog.d("T") { "a step" }
        assertTrue(story(), story().trim().endsWith("I/T: a step"))
    }

    @Test fun aListenerHearsEveryLineAndCannotBreakTheLog() {
        val heard = mutableListOf<String>()
        EzerLog.listener = { heard += it; error("broken listener") }
        EzerLog.init(files)
        EzerLog.i("T", "one")
        EzerLog.w("T", "two")
        assertEquals(listOf("I/T: one", "W/T: two"), heard.map { it.substringAfter(' ').substringAfter(' ') })
        assertEquals(2, story().trim().lines().size)
    }

    @Test fun onlyTheNewestReportsStay() {
        EzerLog.init(files)
        repeat(EzerLog.REPORTS + 1) { n -> EzerLog.report("report $n")!!.setLastModified(1_000_000L * (n + 1)) }
        val reports = EzerLog.files().filter { it.name.startsWith("start-") }.map { it.readText() }.toSet()
        assertEquals((1..EzerLog.REPORTS).map { "report $it" }.toSet(), reports)
    }
}
