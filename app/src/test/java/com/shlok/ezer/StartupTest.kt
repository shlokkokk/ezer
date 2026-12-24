package com.shlok.ezer

import com.shlok.ezer.diag.StartupTimer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class StartupTest {
    private val done = mutableListOf<String>()
    private var skips = 0

    private fun step(name: String, automatic: Boolean = false, run: () -> Unit = {}) = StartupStep(name, automatic) { run(); done += name }

    private fun start(vararg steps: StartupStep, crashLoop: () -> Boolean = { false }) =
        runStartup(steps.toList(), StartupTimer { 0L }, crashLoop, { skips++ }, { 7L })

    @Test fun stepsRunInOrderAndAreMeasured() {
        val report = start(step("a"), step("b", automatic = true), step("c"))
        assertEquals(listOf("a", "b", "c"), done)
        assertEquals(listOf("a", "b", "c"), report.steps.map { it.name })
        assertEquals(7L, report.sinceProcessStartMs)
        assertEquals(0, skips)
    }

    @Test fun afterRepeatedCrashesNothingStartsByItself() {
        var loop = false
        start(step("guard") { loop = true }, step("channels", automatic = true), step("rest"), crashLoop = { loop })
        assertEquals("the guard step decides, not the state before it", listOf("guard", "rest"), done)
        assertEquals(1, skips)
    }

    @Test fun aFailingStepStopsTheStart() {
        assertThrows(IllegalStateException::class.java) { start(step("a") { error("broken") }, step("b")) }
        assertEquals(emptyList<String>(), done)
    }
}
