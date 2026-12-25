package com.shlok.ezer.core.engine.record

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.StreamingChatModel
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.tool.ToolExecution
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** All names, numbers and keys here are made up. */
class RecordingCleanerTest {
    @get:Rule val temp = TemporaryFolder()

    private fun json(s: String) = Json.parseToJsonElement(s) as JsonObject

    private fun recorded(use: suspend (RunRecorder) -> Unit): Recording {
        val file = File(temp.newFolder(), "run.jsonl")
        RunRecorder(file, "private").use { runBlocking { use(it) } }
        return Recording.read(file)
    }

    private suspend fun RunRecorder.result(json: String, args: String = "{}") = tools.call("x", json(args), false) { ToolExecution(json(json)) }

    private fun cleaned(names: List<String> = emptyList(), use: suspend (RunRecorder) -> Unit) = RecordingCleaner(names).clean(recorded(use)).toString()

    private fun gone(text: String, vararg values: String) = values.forEach { assertFalse("\"$it\" is still in\n$text", text.contains(it, ignoreCase = true)) }

    private class Pieces(val texts: List<String>, val reply: ModelReply?) : StreamingChatModel {
        override val capabilities = Capabilities(true, false, 1000, false)
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) = error("not used")
        override suspend fun completeStreaming(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit): ModelReply {
            texts.forEach(onText)
            return reply ?: throw CancellationException("stopped")
        }
    }

    @Test fun keysNumbersAndAddresses() {
        val key = "sk-Abcdefgh12345678ijkl"
        val google = "AIza" + "b1C2".repeat(9)
        val text = cleaned { tape ->
            tape.given("goal") { "Use $key and call +49 170 5550123 or (202) 555-0147, mail robin.example@mail.example" }
            tape.result("""{"ok":true,"output":"Authorization: Bearer abcdefgh12345678","google":"$google","session_token":"q9w8e7r6","phone":2025550147}""")
            tape.result("""{"ok":true,"output":"Your verification code is 482913","link":"https://shop.example.com/u/robin?order=77"}""")
        }
        gone(text, key, google, "5550123", "555-0147", "2025550147", "robin.example", "abcdefgh12345678", "q9w8e7r6", "482913", "/u/robin", "order=77")
        assertTrue(text, "sk-" in text && "@example.com" in text && "https://shop.example.com/page-" in text)
    }

    @Test fun peopleChatsAccountsAndMessages() {
        val text = cleaned { tape ->
            tape.given("goal") { "Write to Robin Example that I am late" }
            tape.result("""{"ok":true,"chat":"Family Example","messages":[{"sender":"Kim","text":"shall we eat at eight?\nbring bread"},{"sender":"李小龙","text":"好的"}],"account":"kim_example_84"}""")
            tape.result("""{"ok":true}""", """{"to":"robin example","text":"i am late, sorry"}""")
        }
        gone(text, "Robin", "Family", "Kim", "eat at eight", "bring bread", "李小龙", "好的", "i am late, sorry")
    }

    @Test fun theSameValueGetsTheSameStandIn() {
        val recording = RecordingCleaner().clean(recorded { tape ->
            tape.given("goal") { "Ask Robin Example" }
            tape.result("""{"ok":true,"sender":"Robin Example"}""")
            tape.result("""{"ok":true,"sender":"Kim Sample"}""")
        })
        val goal = recording.lines[1].str("value")!!
        val senders = recording.lines.mapNotNull { it.obj("content")?.str("sender") }
        assertEquals("Ask ${senders[0]}", goal)
        assertTrue(senders[0] != senders[1])
    }

    @Test fun textInsideOfJsonTextIsFoundAsWell() {
        val inner = """{"ok":true,"messages":[{"sender":"Robin","text":"line one\nRobin says \"hello there\""}]}"""
        val text = cleaned { tape ->
            tape.result(inner)
            tape.model("main") { Pieces(emptyList(), ModelReply(listOf(Part.Text("ok")), StopReason.EndTurn, null)) }.let { m ->
                (m as StreamingChatModel).completeStreaming("s", listOf(Message(Role.Tool, listOf(Part.ToolResult("c", inner, false)), Author.Ezer)), emptyList()) {}
            }
        }
        gone(text, "Robin", "line one", "hello there")
    }

    @Test fun namesThatArriveInPieces() {
        val recording = RecordingCleaner().clean(recorded { tape ->
            tape.given("goal") { "Ask Robin Example for the time" }
            val reply = "I ask Robin Example now"
            (tape.model("main") { Pieces(listOf("I ask Rob", "I ask Robin Exa", reply), ModelReply(listOf(Part.Text(reply)), StopReason.EndTurn, null)) } as StreamingChatModel)
                .completeStreaming("s", emptyList(), emptyList()) {}
        })
        gone(recording.toString(), "Rob", "Exa")
        val shown = mutableListOf<String>()
        val reply = runBlocking { (RunReplay(recording).model("main") as StreamingChatModel).completeStreaming("s", emptyList(), emptyList(), shown::add) }
        assertEquals(3, shown.size)
        assertEquals((reply.parts.single() as Part.Text).text, shown.last())
    }

    @Test fun aReplyThatStopsInTheMiddleOfAName() {
        val text = cleaned { tape ->
            tape.given("goal") { "Ask Robin Example for the time" }
            val m = tape.model("main") { Pieces(listOf("I ask", "I ask Robi"), null) } as StreamingChatModel
            try { m.completeStreaming("s", emptyList(), emptyList()) {} } catch (e: CancellationException) { }
        }
        gone(text, "Robi")
    }

    @Test fun shortenedTextsAreFoundAsWell() {
        val long = "the doctor said everything is fine and we can go home soon"
        val text = cleaned { tape ->
            tape.result("""{"ok":true}""", """{"text":"$long"}""")
            tape.result("""{"ok":true,"done":"typed: ${long.take(30)}…"}""")
        }
        gone(text, "doctor", "everything")
    }

    @Test fun lowerCaseNamesCanBeGiven() = gone(cleaned(listOf("robin")) { it.given("goal") { "text robin good night" } }, "robin")

    @Test fun buttonsDatesAndNumbersStay() {
        val text = cleaned { tape ->
            tape.result("""{"ok":true,"elements":[{"ref":"@e1","role":"button","name":"Send","bounds":[0,460,999,540]},{"ref":"@e2","role":"text","name":"$25"}],"day":"2025-10-24 09:20:11","packageName":"com.example.chat"}""")
        }
        for (kept in listOf("\"Send\"", "\"$25\"", "[0,460,999,540]", "2025-10-24 09:20:11", "com.example.chat", "@e1")) assertTrue("$kept is gone from\n$text", kept in text)
    }

    @Test fun aCleanedRecordingSaysSo() {
        val text = cleaned { it.given("goal") { "Hi" } }
        assertTrue(text.lines().first(), "\"cleaned\":true" in text.lines().first())
    }
}
