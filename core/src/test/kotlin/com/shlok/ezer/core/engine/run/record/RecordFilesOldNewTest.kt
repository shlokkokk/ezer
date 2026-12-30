package com.shlok.ezer.core.engine.run.record

import com.shlok.ezer.core.run.record.RunMetrics
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.random.Random
import com.shlok.ezer.core.run.record.ConversationTokens as OldTokens
import com.shlok.ezer.core.run.record.LegacyEvents as OldEvents
import com.shlok.ezer.core.run.record.RunMetricsStore as OldStore

class RecordFilesOldNewTest {
    @get:Rule val temp = TemporaryFolder()

    private fun metrics(dice: Random, id: String = "run${dice.nextInt(8)}"): RunMetrics {
        fun n() = if (dice.nextInt(4) == 0) 0 else dice.nextInt(5_000)
        val text = """{"runId":"$id","inputTokens":${n()},"outputTokens":${n()},"callsWithoutUsage":${dice.nextInt(2)},"steps":${n()}}"""
        return try { RunMetricsStore.JSON.decodeFromString(RunMetrics.serializer(), text) } catch (e: Exception) { throw AssertionError(text, e) }
    }

    @Test fun theSameTasksStay() {
        for (seed in 0 until 300) {
            val dice = Random(seed)
            val keep = dice.nextInt(1, 9)
            val oldFile = File(temp.newFolder(), "sub/a.jsonl")
            val newFile = File(temp.newFolder(), "sub/a.jsonl")
            val old = OldStore(oldFile, keep)
            val new = RunMetricsStore(newFile, keep)
            repeat(20) {
                when (dice.nextInt(4)) {
                    0, 1 -> metrics(dice, if (dice.nextInt(6) == 0) "" else "run${dice.nextInt(8)}").let { old.append(it); new.append(it) }
                    2 -> { val id = "run${dice.nextInt(9)}"; val now = metrics(dice, id); old.update(id) { now }; new.update(id) { now } }
                    else -> { val ids = List(dice.nextInt(4)) { "run${dice.nextInt(9)}" }.toSet() + if (dice.nextBoolean()) setOf("") else emptySet(); assertEquals(old.byIds(ids), new.byIds(ids)) }
                }
                assertEquals("$seed", if (oldFile.exists()) oldFile.readText() else null, if (newFile.exists()) newFile.readText() else null)
                val n = dice.nextInt(5).takeIf { it > 0 }
                assertEquals(old.recent(n), new.recent(n))
            }
            assertEquals(OldStore.export(old.all()), RunMetricsStore.export(new.all()))
        }
    }

    /** The old store threw away what it could not read, and wrote over a file it could not open. */
    @Test fun linesOfANewerVersionStay() {
        val file = temp.newFile()
        file.writeText("{\"runId\":{}}\nbroken\n\n")
        val store = RunMetricsStore(file)
        store.append(metrics(Random(1), "a"))
        assertEquals(listOf("{\"runId\":{}}", "broken"), file.readLines().take(2))
        assertEquals(listOf("a"), store.all().map { it.runId })
        val folder = temp.newFolder()
        RunMetricsStore(folder).append(metrics(Random(1), "a"))
        assertTrue(folder.isDirectory)
    }

    @Test fun conversationsCountTheSame() {
        for (seed in 0 until 3_000) {
            val dice = Random(seed)
            val known = List(dice.nextInt(5)) { metrics(dice) }.associateBy { it.runId }
            val ids = List(dice.nextInt(6)) { "run${dice.nextInt(8)}" }
            assertEquals(OldTokens.of(ids, known).toString(), ConversationTokens.of(ids, known).toString())
            assertEquals(OldTokens.of(ids, known)?.partial, ConversationTokens.of(ids, known)?.partial)
            for (m in known.values + null) for (side in listOf(true, false)) assertEquals(OldTokens.turn(m, side), ConversationTokens.turn(m, side))
        }
    }

    @Test fun oldLinesReadTheSame() {
        for (seed in 0 until 5_000) {
            val dice = Random(seed)
            val line = buildJsonObject {
                for (name in listOf("type", "atMs", "step", "site", "app", "names", "inputs", "focused", "screenshotId", "other")) if (dice.nextInt(4) > 0) put(name, when (name) {
                    "type" -> JsonPrimitive(listOf("screen_text", "screen_saved", "state").random(dice))
                    "names" -> buildJsonArray { repeat(dice.nextInt(4)) { add(listOf(JsonPrimitive("a$it"), JsonPrimitive(3), JsonNull, buildJsonArray { }).random(dice)) } }
                    else -> listOf(JsonPrimitive("x"), JsonPrimitive(5), JsonNull, buildJsonObject { }).random(dice)
                })
            }
            assertEquals("$line", OldEvents.upgrade(line).toString(), FormerEvents.upgrade(line).toString())
        }
        assertEquals(JsonPrimitive(1), FormerEvents.upgrade(JsonPrimitive(1)))
    }
}
