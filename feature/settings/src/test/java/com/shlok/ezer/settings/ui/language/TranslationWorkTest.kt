package com.shlok.ezer.settings.ui.language

import kotlinx.coroutines.test.advanceTimeBy
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.translate.EnglishLine
import com.shlok.ezer.i18n.LanguagePacks
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class TranslationWorkTest {
    @get:Rule val folder = TemporaryFolder()

    private val english = (1..100).map { EnglishLine("chat.line_$it", "Line number $it") }
    private val packs by lazy { LanguagePacks(File(folder.root, "packs"), File(folder.root, "checked"), "1") { english } }
    private val marker by lazy { File(folder.root, "no_backup/translating") }
    private val shown = mutableListOf<String>()

    /** Answers every text, as many requests as [good] says, and then does [after]. */
    private inner class Fake(private val good: Int = Int.MAX_VALUE, private val after: suspend () -> Unit = {}) : ChatModel {
        override val capabilities = Capabilities(contextTokens = 100_000, vision = false, toolCalls = false, reasoning = false)
        override val name = "fake"
        val asked = AtomicInteger()

        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            if (asked.incrementAndGet() > good) after()
            val ids = Regex("\"id\":\"([^\"]+)\"").findAll((messages.single().parts.single() as Part.Text).text).map { it.groupValues[1] }
            return ModelReply(listOf(Part.Text(ids.joinToString("\n") { """{"id": "$it", "text": "पंक्ति"}""" })), StopReason.EndTurn, null)
        }
    }

    private fun TestScope.work(model: ChatModel?) = TranslationWork(packs, marker, backgroundScope, { model }, { shown += it }, now = { testScheduler.currentTime })

    @Test fun translatesEverythingAndShowsItOnce() = runTest {
        val work = work(Fake())
        assertTrue(work.start("hi"))
        assertTrue(marker.isFile)
        runCurrent()
        assertEquals(TranslationState("hi", 100, 100, TranslationState.Stage.Finished), work.state.value)
        assertEquals(100, packs.read("hi")!!.lines.size)
        assertEquals("fake", packs.read("hi")!!.source)
        assertEquals(listOf("hi"), shown)
        assertEquals(listOf("hi"), packs.installed.value)
        assertFalse(marker.exists())
    }

    @Test fun anErrorKeepsWhatIsThereAndTheNextStartAsksOnlyForTheRest() = runTest {
        work(Fake(good = 1) { throw IOException("offline") }).apply { start("hi"); runCurrent() }.state.value!!.let {
            assertEquals(TranslationState.Stage.Failed, it.stage)
            assertEquals("offline", it.problem)
        }
        assertEquals(40, packs.read("hi")!!.lines.size)
        assertFalse(marker.exists())
        val again = Fake()
        val state = work(again).apply { start("hi"); runCurrent() }.state.value!!
        assertEquals(60, state.total)
        assertEquals(2, again.asked.get())
        assertEquals(100, packs.read("hi")!!.lines.size)
    }

    @Test fun aLimitByTheMinuteIsWaitedForAndTheRestGoesOneByOne() = runTest {
        var left = 2 // The service refuses twice, whoever asks.
        val model = Fake(good = 1) { if (left-- > 0) throw ModelError.RateLimited(null) }
        val work = work(model).apply { start("hi"); runCurrent() }
        assertTrue(work.state.value!!.running)
        assertTrue(work.state.value!!.waiting)
        assertEquals("kept while waiting", 40, packs.read("hi")!!.lines.size)
        advanceTimeBy(59_000)
        assertEquals("nothing is asked within the minute", 2, model.asked.get())
        advanceTimeBy(62_000) // The second refusal costs another minute.
        assertEquals(TranslationState("hi", 100, 100, TranslationState.Stage.Finished), work.state.value)
    }

    @Test fun aLimitByTheDayEndsAfterSomeMinutesAndKeepsWhatIsThere() = runTest {
        val model = Fake(good = 1) { throw ModelError.RateLimited(null) }
        val work = work(model).apply { start("hi"); runCurrent() }
        advanceTimeBy(20 * 60_000)
        assertEquals(TranslationState.Stage.Failed, work.state.value!!.stage)
        assertFalse(work.state.value!!.waiting)
        assertEquals(40, packs.read("hi")!!.lines.size)
        assertEquals("the part that is there is shown", listOf("hi"), shown)
        assertTrue("asked ${model.asked.get()} times", model.asked.get() <= 7)
    }

    @Test fun anErrorDoesNotThrowAwayARequestThatIsUnderWay() = runTest {
        val gate = CompletableDeferred<Unit>()
        var first = true
        val work = work(Fake(good = 0) { if (first) { first = false; gate.await() } else throw ModelError.QuotaExceeded() })
        work.start("hi")
        runCurrent()
        assertTrue(work.state.value!!.running)
        gate.complete(Unit)
        runCurrent()
        assertEquals(TranslationState.Stage.Failed, work.state.value!!.stage)
        assertEquals(40, packs.read("hi")!!.lines.size)
    }

    @Test fun stoppingWhileWaitingStopsAtOnce() = runTest {
        val work = work(Fake(good = 1) { throw ModelError.RateLimited(null) }).apply { start("hi"); runCurrent() }
        work.stop()
        runCurrent()
        assertEquals(TranslationState.Stage.Stopped, work.state.value!!.stage)
        assertFalse(work.state.value!!.waiting)
    }

    @Test fun afterTheEndOfTheProcessItGoesOn() = runTest {
        work(Fake(good = 1) { awaitCancellation() }).apply { start("hi"); runCurrent() }
        assertTrue(marker.isFile)
        val next = work(Fake())
        next.resume()
        runCurrent()
        assertEquals(TranslationState.Stage.Finished, next.state.value!!.stage)
        assertEquals(100, packs.read("hi")!!.lines.size)
    }

    @Test fun nothingGoesOnThatTheUserStopped() = runTest {
        val work = work(Fake(good = 1) { awaitCancellation() })
        work.start("hi")
        runCurrent()
        assertTrue(work.start("hi"))
        assertFalse(work.start("de"))
        work.stop()
        runCurrent()
        assertEquals(TranslationState.Stage.Stopped, work.state.value!!.stage)
        val next = work(Fake())
        next.resume()
        runCurrent()
        assertNull(next.state.value)
        assertTrue(shown.isEmpty())
    }

    @Test fun aBatchThatEndsAfterStoppingIsNotLostAndDoesNotOverwrite() = runTest {
        val gate = CompletableDeferred<Unit>()
        val work = work(Fake(good = 1) { gate.await() })
        work.start("hi")
        runCurrent()
        work.stop()
        gate.complete(Unit)
        work.start("hi")
        runCurrent()
        assertEquals(TranslationState.Stage.Finished, work.state.value!!.stage)
        assertEquals(100, packs.read("hi")!!.lines.size)
    }

    @Test fun deletingStopsAndLeavesNothing() = runTest {
        val work = work(Fake(good = 1) { awaitCancellation() })
        work.start("hi")
        runCurrent()
        work.delete("hi")
        assertNull(work.state.value)
        assertTrue(packs.installed.value.isEmpty())
        assertNull(packs.read("hi"))
        assertFalse(marker.exists())
    }

    @Test fun withoutAModelNothingIsWritten() = runTest {
        val work = work(null)
        work.start("hi")
        runCurrent()
        assertEquals(TranslationState.Stage.NoModel, work.state.value!!.stage)
        assertFalse(marker.exists())
        assertTrue(packs.installed.value.isEmpty())
    }

    @Test fun languagesAreFoundByEveryName() {
        val all = languagesToAdd(listOf("en", "hi", "de", "de", "in", "id", "und", "xx", ""), installed = listOf("de"))
        assertEquals(setOf("hi", "id"), all.toSet())
        listOf("hin", "हिन्दी", "HI", " hindi ", "").forEach { assertTrue(it, matches("hi", it, Locale.ENGLISH)) }
        assertTrue(matches("de", "allemand", Locale.FRENCH))
        assertFalse(matches("hi", "german", Locale.ENGLISH))
        assertEquals("Deutsch", languageName("de"))
        assertNull(languageHint("de", Locale.GERMAN))
        assertEquals("German", languageHint("de", Locale.ENGLISH))
    }

    @Test fun estimatesAreRound() {
        assertEquals(listOf(0, 7, 99, 100, 120_000, 1_000), listOf(0, 7, 99, 101, 123_456, 999).map(::roughly))
    }
}
