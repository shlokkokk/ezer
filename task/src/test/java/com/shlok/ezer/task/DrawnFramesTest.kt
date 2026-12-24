package com.shlok.ezer.task

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DrawnFramesTest {
    private val frames = MutableSharedFlow<String?>(extraBufferCapacity = 16)
    private val seen = mutableListOf<String?>()

    private fun TestScope.watch() {
        backgroundScope.launch { frames.onceDrawn({ it.startsWith("empty") }, now = { currentTime }).collect { seen += it } }
        runCurrent()
    }

    private fun TestScope.shows(frame: String?) { frames.tryEmit(frame); runCurrent() }

    @Test
    fun theFirstPictureIsTheOneWithSomethingOnIt() = runTest {
        watch()
        shows("empty screen"); advanceTimeBy(300); shows("empty start page"); advanceTimeBy(600); shows("WhatsApp")
        assertEquals(listOf<String?>("WhatsApp"), seen)
        advanceTimeBy(10_000)
        assertEquals("the empty ones never come later", listOf<String?>("WhatsApp"), seen)
    }

    @Test
    fun anAppThatStaysEmptyIsShownInTheEnd() = runTest {
        watch()
        shows("empty 1"); advanceTimeBy(1_000); shows("empty 2"); advanceTimeBy(1_000)
        assertEquals(emptyList<String?>(), seen)
        advanceTimeBy(600)
        assertEquals("the wait counts from the first empty one", listOf<String?>("empty 2"), seen)
        shows("empty 3")
        assertEquals(listOf<String?>("empty 2", "empty 3"), seen)
    }

    @Test
    fun theNextAppIsWaitedForMoreShortly() = runTest {
        watch()
        shows("WhatsApp"); shows("empty"); advanceTimeBy(500); shows("Maps")
        assertEquals(listOf<String?>("WhatsApp", "Maps"), seen)
        shows("empty"); advanceTimeBy(701)
        assertEquals(listOf<String?>("WhatsApp", "Maps", "empty"), seen)
    }

    @Test
    fun aPictureThatIsNotAllowedGoesAwayAtOnce() = runTest {
        watch()
        shows("WhatsApp"); shows("empty"); shows(null); advanceTimeBy(10_000)
        assertEquals(listOf("WhatsApp", null), seen)
    }

    @Test
    fun onlyAPageWithNothingAroundTheMiddleIsEmpty() {
        val grey = 0xFF808080.toInt(); val white = 0xFFFFFFFF.toInt()
        assertTrue("one colour", looksEmpty(360, 780) { _, _ -> grey })
        assertTrue("nothing drawn at all", looksEmpty(360, 780) { _, _ -> 0 })
        assertTrue("start page with an icon", looksEmpty(360, 780) { x, y -> if (x in 130..230 && y in 340..440) grey else white })
        assertFalse("a bar at the top", looksEmpty(360, 780) { _, y -> if (y < 60) grey else white })
        assertFalse("one line of a list", looksEmpty(360, 780) { x, y -> if (y in 200..240 && x < 200) grey else white })
        assertFalse("sideways", looksEmpty(780, 360) { x, _ -> if (x < 80) grey else white })
    }
}
