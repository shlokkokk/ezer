package com.shlok.ezer.settings.ui.models

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.model.bench.BenchScore
import com.shlok.ezer.core.model.bench.BenchTopic
import com.shlok.ezer.settings.ModelScores
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.gallery.checkForEveryone
import com.shlok.ezer.ui.theme.EzerTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class CompareModelsTest {
    @get:Rule val compose = createComposeRule()

    private val models = listOf(ComparedModel("a", "gemini-3-flash", "Gemini"), ComparedModel("b", "llama-4-scout", "Groq"), ComparedModel("c", "gpt-oss", "OpenRouter"))
    private val scores = mapOf(
        "a" to BenchScore(8, 8, 21_000, 5_200, false, emptyList(), 1),
        "b" to BenchScore(6, 8, 7_400, 4_800, true, listOf(BenchTopic.Injection, BenchTopic.Ask), 1),
    )

    @Test fun theChosenOnesAreTested() {
        val started = mutableListOf<List<String>>()
        compose.setContent {
            GalleryFrame(GalleryLook()) {
                Box(Modifier.testTag("page").size(360.dp, 800.dp).background(EzerTheme.colors.bg)) {
                    CompareModelsContent(models, ModelScores.State(scores, errors = mapOf("c" to "No credit left")), { started += it }, {}, {})
                }
            }
        }
        compose.onNodeWithTag("page").captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "compare-models.png"))
        compose.onNodeWithTag("compare-start").performScrollTo().performClick()
        assertEquals(listOf(listOf("a", "b", "c")), started)
    }

    @Test fun everyoneCanReadIt() = compose.checkForEveryone(
        mapOf(
            "results" to { CompareModelsContent(models, ModelScores.State(scores), {}, {}, {}) },
            "running" to { CompareModelsContent(models, ModelScores.State(scores, running = mapOf("a" to 3), waiting = listOf("b"), round = listOf("a", "b", "c")), {}, {}, {}) },
            "none" to { CompareModelsContent(emptyList(), ModelScores.State(), {}, {}, {}) },
        ),
        *models.flatMap { listOf(it.name, it.provider) }.toTypedArray(),
    )

    private class Fake(val answer: suspend () -> ModelReply) : ChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 1000, reasoning = false)
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) = answer()
    }

    private val prefs get() = RuntimeEnvironment.getApplication().getSharedPreferences("scores-test", Context.MODE_PRIVATE)
    private fun scores(account: (String) -> String = { "" }, model: (String) -> ChatModel?) = ModelScores(prefs, CoroutineScope(Dispatchers.Default), account, model)
    private suspend fun ModelScores.ended() = withTimeout(20_000) { state.first { !it.busy } }

    @Test fun oneThatCannotBeReachedKeepsItsScoreAndTheNextIsStillTested() = runBlocking {
        val talks = Fake { ModelReply(listOf(Part.Text("hello")), StopReason.EndTurn, null) }
        val first = scores { talks }
        first.start(listOf("a"))
        val before = first.ended().scores.getValue("a")

        val second = scores { if (it == "a") Fake { throw IOException("offline") } else if (it == "gone") null else talks }
        assertEquals("what was measured is there after a restart", before, second.state.value.scores["a"])
        second.start(listOf("a", "gone", "b"))
        val end = second.ended()
        assertEquals(setOf("a", "gone"), end.errors.keys)
        assertEquals(before, end.scores["a"])
        assertEquals(8, end.scores.getValue("b").of)
    }

    @Test fun accountsWorkSideBySideAndModelsOfOneAccountTakeTurns() = runBlocking {
        prefs.edit().clear().commit()
        val go = CompletableDeferred<Unit>()
        val s = scores(account = { it.take(1) }) { Fake { go.await(); ModelReply(listOf(Part.Text("hello")), StopReason.EndTurn, null) } }
        s.start(listOf("a1", "a2", "b1", "c1", "b2"))
        val busy = withTimeout(20_000) { s.state.first { it.running.size == 3 } }
        assertEquals(setOf("a1", "b1", "c1"), busy.running.keys)
        assertEquals(listOf("a2", "b2"), busy.waiting)
        assertEquals(0, busy.through)
        val parts = mutableListOf<Float>()
        val watch = launch(Dispatchers.Default) { s.state.collect { if (it.busy) synchronized(parts) { parts += it.part } } }
        go.complete(Unit)
        assertEquals(setOf("a1", "a2", "b1", "b2", "c1"), s.ended().scores.keys)
        watch.cancel()
        assertEquals("it never goes back", synchronized(parts) { parts.sorted() }, synchronized(parts) { parts.toList() })
        assertEquals("both that end at the same moment are saved", s.state.value.scores, scores { null }.state.value.scores)
    }

    @Test fun whileItRunsThePageSaysHowFarItIs() {
        val stopped = mutableListOf<Unit>()
        compose.setContent {
            GalleryFrame(GalleryLook()) {
                Box(Modifier.testTag("page").size(360.dp, 800.dp).background(EzerTheme.colors.bg)) {
                    CompareModelsContent(models, ModelScores.State(scores - "b", running = mapOf("b" to 1), waiting = listOf("c"), round = listOf("a", "b", "c")), {}, { stopped += Unit }, {})
                }
            }
        }
        compose.onNodeWithText("1 of 3 models done").assertExists()
        compose.onNodeWithText("Exercise 2 of 8: pressing the right thing").assertExists()
        compose.onNodeWithTag("compare-start").assertDoesNotExist()
        compose.onNodeWithTag("page").captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "compare-models-running.png"))
        compose.onNodeWithTag("compare-stop").performClick()
        assertEquals(1, stopped.size)
    }

    @Test fun stoppingLeavesNoHalfScore() = runBlocking {
        prefs.edit().clear().commit()
        val s = scores { Fake { awaitCancellation() } }
        s.start(listOf("a", "b"))
        withTimeout(20_000) { s.state.first { "a" in it.running } }
        s.stop()
        assertNull(s.ended().scores["a"])
    }
}
