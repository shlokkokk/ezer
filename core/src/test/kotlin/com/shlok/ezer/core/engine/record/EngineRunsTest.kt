package com.shlok.ezer.core.engine.record

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Plays every recorded run against today's engine. The files in `engine-runs` are made by this test with -PupdateSnapshots. They keep only a
 * mark of the prompts and tool descriptions, so a change there needs new files, and so does any wanted change of what a model is sent.
 */
class EngineRunsTest {
    @get:Rule val temp = TemporaryFolder()

    private val dir = File("src/test/resources/engine-runs")

    @Before fun makeFiles() {
        if (System.getProperty("ezer.updateSnapshots") != "true" || made) return
        dir.mkdirs()
        EngineRuns.ALL.forEach { file(it).writeText(record(it).toString()) }
        made = true
    }

    private fun file(run: EngineRuns.Run) = File(dir, "${run.name}.jsonl")

    private fun record(run: EngineRuns.Run, detail: PromptDetail = PromptDetail.Mark, below: RunTape? = null): Recording {
        val target = File(temp.newFolder(), "run.jsonl")
        RunRecorder(target, run.name, detail = detail).use { recorder ->
            play(run, if (below == null) recorder else RecordedAgain(recorder, below))
            assertEquals(null, recorder.problem)
        }
        return Recording.read(target)
    }

    private fun play(run: EngineRuns.Run, tape: RunTape) = runTest {
        val end = run.play(this, EngineStage(tape))
        tape.end(end::class.simpleName.orEmpty(), end.words)
    }

    private fun eachRun(check: (EngineRuns.Run) -> Unit) {
        val bad = EngineRuns.ALL.mapNotNull { run -> try { check(run); null } catch (e: Throwable) { "${run.name}: $e" } }
        if (bad.isNotEmpty()) fail(bad.joinToString("\n"))
    }

    @Test fun recordingAgainGivesTheSameFiles() = eachRun { run ->
        val first = record(run).toString()
        assertEquals(first, record(run).toString())
        assertTrue("No ${file(run)}. Make it with ./gradlew :core:test --tests '*EngineRunsTest' -PupdateSnapshots", file(run).isFile)
        assertEquals("If the change is wanted, make the files again with -PupdateSnapshots", file(run).readText(), first)
    }

    @Test fun everyRecordedRunHasItsTest() =
        assertEquals(EngineRuns.ALL.map { it.name }.sorted(), dir.listFiles().orEmpty().map { it.nameWithoutExtension }.sorted())

    /** The fake phone runs, and every result, request and the order of all steps have to be the recorded ones. */
    @Test fun todaysEngineGivesTheRecordedRuns() = eachRun { run ->
        val recording = Recording.read(file(run))
        assertTrue(recording.complete)
        val replay = RunReplay(recording, ToolReplay.Checked)
        val again = record(run, below = replay)
        replay.finish()
        assertEquals(recording.toString(), again.toString())
        assertEquals(emptyList<RecordingDifference>(), RecordingCompare.differences(recording, again))
    }

    /** No fake phone, web page or MCP server is asked here. Only the phone tools run, on what the phone answered before. */
    @Test fun recordedResultsAreEnoughToReplay() = eachRun { run ->
        val replay = RunReplay(Recording.read(file(run)), ToolReplay.Recorded)
        play(run, replay)
        replay.finish()
    }

    @Test fun aCleanedRunCanStillBeReplayed() = eachRun { run ->
        val cleaned = RecordingCleaner().clean(record(run, PromptDetail.Full))
        val replay = RunReplay(cleaned, ToolReplay.Recorded)
        play(run, replay)
        replay.finish()
    }

    @Test fun nothingPrivateIsLeftInACleanedRun() {
        val raw = record(EngineRuns.ALL.single { it.name == "message" }, PromptDetail.Full)
        val text = RecordingCleaner().clean(raw).toString()
        assertTrue("Robin" in raw.toString() && "lake" in raw.toString())
        for (word in listOf("Robin", "at the lake", "See you")) assertTrue("\"$word\" is still there", !text.contains(word, ignoreCase = true))
    }

    private companion object {
        var made = false
    }
}
