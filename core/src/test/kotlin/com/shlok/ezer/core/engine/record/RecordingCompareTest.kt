package com.shlok.ezer.core.engine.record

import com.shlok.ezer.core.engine.record.RecordingDifference.Kind
import com.shlok.ezer.core.testing.fakeModel
import com.shlok.ezer.core.tool.ToolExecution
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RecordingCompareTest {
    @get:Rule val temp = TemporaryFolder()

    private fun json(s: String) = Json.parseToJsonElement(s) as JsonObject

    /** Each call is "name args result", and a name with "!" changes something. */
    private fun run(vararg calls: String, steps: Int = 2, end: String = "done") = File(temp.newFolder(), "run.jsonl").let { file ->
        RunRecorder(file, "run").use { tape ->
            runBlocking {
                val model = tape.model("main") { fakeModel { repeat(steps) { answer("a") } } }
                repeat(steps) { model.complete("s", emptyList(), emptyList()) }
                calls.map { it.split(' ') }.forEach { (name, args, result) ->
                    tape.tools.call(name.removeSuffix("!"), json(args), name.endsWith("!")) { ToolExecution(json(result)) }
                }
            }
            tape.end("Succeeded", end)
        }
        Recording.read(file)
    }

    private val tap = """tap! {"ref":1} {"ok":true}"""
    private val look = """look {} {"seen":"a"}"""
    private val send = """send! {"to":"a"} {"ok":true}"""

    private fun kinds(old: Recording, new: Recording) = RecordingCompare.differences(old, new).map { it.kind }

    @Test fun equalRunsHaveNoDifference() = assertEquals(emptyList<Kind>(), kinds(run(look, tap, look), run(look, tap, look)))

    @Test fun missingAndNewCalls() {
        assertEquals(listOf(Kind.Outward), kinds(run(look, tap, send), run(look, tap)))
        assertEquals(listOf(Kind.Outward), kinds(run(look, send), run(look, send, send)))
        assertEquals(listOf(Kind.Call), kinds(run(look, tap), run(look, look, tap)))
    }

    @Test fun otherValuesAreOneDifference() {
        val found = RecordingCompare.differences(run(look, send, look), run(look, """send! {"to":"b"} {"ok":true}""", look))
        assertEquals(listOf(Kind.Outward), found.map { it.kind })
        assertTrue(found.single().what, "\"a\"" in found.single().what && "\"b\"" in found.single().what)
    }

    @Test fun anotherOrder() = assertEquals(listOf(Kind.Order), kinds(run(tap, send), run(send, tap)))

    @Test fun anotherResult() = assertEquals(listOf(Kind.Result), kinds(run(look, tap), run("""look {} {"seen":"b"}""", tap)))

    @Test fun stepsAndEnd() {
        assertEquals(listOf(Kind.Steps), kinds(run(look, steps = 2), run(look, steps = 3)))
        assertEquals(listOf(Kind.End), kinds(run(look), run(look, end = "other")))
    }
}
