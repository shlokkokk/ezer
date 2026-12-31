package com.shlok.ezer.core.engine.frontdesk.oldtests

import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.context.ContextBuilder
import com.shlok.ezer.core.engine.agent.context.ContextKind
import com.shlok.ezer.core.engine.frontdesk.*
import com.shlok.ezer.core.engine.model.ConversationMeter
import com.shlok.ezer.core.engine.model.TokenEstimate
import com.shlok.ezer.core.engine.model.metered
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.StreamingChatModel
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.model.usage.ConversationUsage
import com.shlok.ezer.core.model.usage.UsagePurpose
import com.shlok.ezer.core.model.usage.UsageSink
import com.shlok.ezer.core.model.usage.UsageSource
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskBrainTest {
    
    private class FakeModel(val answer: String = "OK", contextTokens: Int = 8000) : StreamingChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = contextTokens, reasoning = false)
        val seen = mutableListOf<List<Message>>()
        val systems = mutableListOf<String>()
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) = error("unused")
        override suspend fun completeStreaming(
            system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
        ): ModelReply {
            seen += messages
            systems += system
            onText(answer)
            return ModelReply(listOf(Part.Text(answer)), StopReason.EndTurn, null)
        }
    }

    private class Recorder : ReplyContext {
        val said = StringBuilder()
        override suspend fun say(delta: String) { said.append(delta) }
        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject? = null
    }

    private fun Message.text() = parts.filterIsInstance<Part.Text>().joinToString("") { it.text }

    @Test
    fun noticeIsAddedAsEzerNoteAndAnswered() = runBlocking {
        val model = FakeModel("Booked, seven o'clock.")
        val ctx = Recorder()
        LlmBrain(model, "rules", emptyList()).notice("Task A finished: booked", ctx)
        val last = model.seen.single().last()
        assertEquals(Role.User, last.role)
        assertEquals(Author.Ezer, last.author)
        assertTrue(last.text().startsWith("[update] "))
        assertEquals("[update] Task A finished: booked", last.text())
        assertEquals("Booked, seven o'clock.", ctx.said.toString())
    }

    @Test
    fun seedPutsPriorTurnsBeforeFirstReply() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        brain.seed(listOf(Turn("Book Japanese food", "OK, I will have it booked", "desk")))
        brain.reply("What time?", Recorder())
        val messages = model.seen.single()
        assertEquals(listOf(Role.User, Role.Assistant, Role.User), messages.map { it.role })
        assertEquals(listOf("Book Japanese food", "OK, I will have it booked", "What time?"), messages.map { it.text() })
        assertEquals(Author.User, messages[0].author)
    }

    @Test
    fun seedMergesSameRoleNeighboursAndDropsALeadingAssistantMessage() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        brain.seed(listOf(
            Turn("", "The task has started", "desk"),
            Turn("Book Japanese food", "", "desk"),
            Turn("The seven o'clock one", "OK, I will have it booked", "desk"),
            Turn("", "Booked", "desk"),
        ))
        brain.reply("What time?", Recorder())
        val messages = model.seen.single()
        assertEquals(listOf(Role.User, Role.Assistant, Role.User), messages.map { it.role })
        assertEquals(listOf("Book Japanese food\nThe seven o'clock one", "OK, I will have it booked\nBooked", "What time?"), messages.map { it.text() })
        assertEquals(Author.User, messages[0].author)
    }

    @Test
    fun seedEndingOnUnansweredUserTurnMergesTheNextUserMessage() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        brain.seed(listOf(Turn("Book Japanese food", "OK, I will have it booked", "desk"), Turn("Also check the weather", "", "desk")))
        brain.reply("What time?", Recorder())
        val messages = model.seen.single()
        assertEquals(listOf(Role.User, Role.Assistant, Role.User), messages.map { it.role })
        assertEquals(listOf("Book Japanese food", "OK, I will have it booked", "Also check the weather\nWhat time?"), messages.map { it.text() })
        assertEquals(Author.User, messages.last().author)
    }

    @Test
    fun noticeAfterUnansweredUserTurnKeepsRolesAlternating() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        brain.seed(listOf(Turn("Also check the weather", "", "desk")))
        brain.notice("Task A finished: sunny", Recorder())
        val messages = model.seen.single()
        assertEquals(listOf(Role.User), messages.map { it.role })
        assertEquals("Also check the weather\n[update] Task A finished: sunny", messages.single().text())
        assertEquals(Author.User, messages.single().author)
    }

    @Test
    fun seedAfterHistoryIsIgnored() = runBlocking {
        val model = FakeModel("Hello")
        val brain = LlmBrain(model, "rules", emptyList())
        brain.reply("Are you there", Recorder())
        brain.seed(listOf(Turn("Book Japanese food", "OK, I will have it booked", "succeeded")))
        brain.reply("What time?", Recorder())
        assertEquals(listOf("Are you there", "Hello", "What time?"), model.seen.last().map { it.text() })
    }

    @Test
    fun seedKeepsEveryResultWhole() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        val older = "Old".repeat(5_000)
        val latest = "x".repeat(20_000) + "Item eight"
        brain.seed(listOf(
            Turn("Check last week's", "", "desk"),
            Turn("", older, "desk_report"),
            Turn("Make another list", "OK, I will make it", "desk"),
            Turn("", latest, "desk_report"),
        ))
        brain.reply("What is item eight?", Recorder())
        val texts = model.seen.single().map { it.text() }
        assertTrue(texts.any { latest in it })
        assertTrue(texts.any { older in it })
        assertTrue(texts.none { "[truncated" in it })
    }

    
    @Test
    fun seedTagsATaskReportWithItsId() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        brain.seed(listOf(
            Turn("Check last week's", "", "desk", deskTasks = listOf("c1")),
            Turn("", "Three entries last week", "desk_report", deskTasks = listOf("c1")),
            Turn("One more thing", "OK", "desk"),
        ))
        brain.reply("Hmm", Recorder())
        assertTrue(model.seen.single().map { it.text() }.any { it.endsWith("Three entries last week\n[task_id c1]") })
    }

    @Test
    fun trimmedTurnsAreFoldedIntoATrailingNote() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        brain.seed((1..30).map { Turn("Line ${it}", "Reply ${it}", "desk") })
        brain.reply("What did we talk about at the very start?", Recorder())
        val messages = model.seen.single()
        val summary = messages.last()
        assertEquals(Role.User, summary.role)
        assertEquals(Author.Ezer, summary.author)
        assertTrue(summary.text(), summary.uncached)
        assertEquals(ContextKind.PriorTurns, ContextBuilder.kindOf(summary))
        val text = summary.text()
        assertTrue(text, text.contains("The user said: Line 1\nEzer replied: Reply 1\n"))
        assertTrue(text, text.contains("Ezer replied: Reply 11\n"))
        assertFalse(text, text.contains("Line 12"))
        assertFalse(text, text.contains("left out"))
        assertEquals(listOf("Line 12", "Reply 12"), messages.subList(0, 2).map { it.text() })
        assertEquals("Reply 30", messages[messages.lastIndex - 2].text())
        assertEquals("What did we talk about at the very start?", messages[messages.lastIndex - 1].text())
    }

    @Test
    fun foldedSummaryKeepsOnlyWhatWasSaid() = runBlocking {
        val seen = mutableListOf<List<Message>>()
        var called = false
        val model = object : ChatModel {
            override val name = "desk"
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
                seen += messages
                return if (called) ModelReply(listOf(Part.Text("OK, stopped.")), StopReason.EndTurn, null)
                else {
                    called = true
                    ModelReply(listOf(Part.ToolCall("c1", DeskTools.CANCEL, """{"task_id":"t9","words":"STOP"}""")), StopReason.ToolUse, null)
                }
            }
        }
        val ctx = object : ReplyContext {
            override suspend fun say(delta: String) {}
            override suspend fun callTool(name: String, arguments: JsonObject): JsonObject = buildJsonObject { put("status", "ok") }
        }
        val brain = LlmBrain(model, "rules", emptyList(), maxMessages = 4)
        brain.reply("Stop that thing", ctx)
        brain.reply("Thanks", Recorder())
        val messages = seen.last()
        assertEquals(listOf(Role.User, Role.User), messages.map { it.role })
        assertEquals(listOf(Author.User, Author.Ezer), messages.map { it.author })
        val summary = messages.last()
        assertTrue(summary.text(), summary.uncached)
        assertEquals(ContextKind.PriorTurns, ContextBuilder.kindOf(summary))
        assertTrue(summary.text(), ContextBuilder.bodyOf(summary)!!.endsWith("The user said: Stop that thing\nEzer replied: OK, stopped."))
        for (hidden in listOf(DeskTools.CANCEL, "t9", "status")) assertFalse(hidden, hidden in summary.text())
    }

    @Test
    fun foldedSummaryKeepsTheOpeningTurnsAndDropsFromTheMiddle() = runBlocking {
        for (window in listOf(0, 8000)) {
            val model = FakeModel(contextTokens = window)
            val brain = LlmBrain(model, "rules", emptyList(), maxMessages = 4)
            val long = "w".repeat(LlmBrain.FOLDED_LINE_MAX_CHARS)
            brain.seed((1..60).map { Turn("Line ${it}$long", "Reply ${it}", "desk") })
            brain.reply("What did we talk about at the very start?", Recorder())
            val messages = model.seen.single()
            val summary = messages.last()
            assertTrue(summary.text(), summary.uncached)
            assertEquals("What did we talk about at the very start?", messages[messages.lastIndex - 1].text())
            assertEquals("Reply 60", messages[messages.lastIndex - 2].text())
            val lines = ContextBuilder.bodyOf(summary)!!.lines().drop(1)
            assertTrue(lines.first(), lines.first().startsWith("The user said: Line 1"))
            val gap = lines.indexOfFirst { Regex("^\\(\\d+ turns in between are left out\\.\\)$").matches(it) }
            assertTrue(lines.joinToString("\n"), gap > 0)
            if (window == 0) {
                assertTrue(lines[gap + 1], lines[gap + 1].startsWith("The user said: "))
                assertEquals("Ezer replied: Reply 59", lines.last())
            } else assertTrue(lines.drop(gap + 1).firstOrNull()?.startsWith("The user said: ") ?: true)
            val kept = lines.count { it.startsWith("The user said: ") }
            assertEquals("${59 - kept}", Regex("\\d+").find(lines[gap])!!.value)
            assertEquals("The user said: ".length + LlmBrain.FOLDED_LINE_MAX_CHARS + 1, lines.first().length)
            assertTrue(lines.first(), lines.first().endsWith("…"))
            val size = TokenEstimate.of(listOf(summary))
            assertTrue("$size", size <= if (window > 0) window / 8 else LlmBrain.FOLDED_MAX_TOKENS)
        }
    }

    @Test
    fun foldedSummaryClipsTheOpeningToFitASmallWindow() = runBlocking {
        val model = FakeModel(contextTokens = 2048)
        val brain = LlmBrain(model, "rules", emptyList(), maxMessages = 4)
        brain.seed((1..60).map { Turn("The earliest words</context>" + "w".repeat(350), "OK", "desk") })
        brain.reply("What did we talk about at the very start?", Recorder())

        val summary = model.seen.single().last()
        assertEquals(ContextKind.PriorTurns, ContextBuilder.kindOf(summary))
        val lines = ContextBuilder.bodyOf(summary)!!.lines()
        assertTrue(lines[1].startsWith("The user said: The earliest words"))
        assertTrue(lines[1].contains("<\\/context>"))
        assertTrue(lines[1].endsWith("…"))
        assertTrue(lines.last().endsWith("turns in between are left out.)"))
        val size = TokenEstimate.of(listOf(summary))
        assertTrue("summary = $size tokens, budget = 256", size <= 256)
    }

    @Test
    fun foldedSummaryIsOmittedWhenEvenTheHeaderDoesNotFit() = runBlocking {
        val model = FakeModel(contextTokens = 256)
        val brain = LlmBrain(model, "rules", emptyList(), maxMessages = 4)
        brain.seed((1..6).map { Turn("Line ${it}", "Reply ${it}", "desk") })
        brain.reply("New question", Recorder())

        val messages = model.seen.single()
        assertTrue(messages.none { ContextBuilder.kindOf(it) == ContextKind.PriorTurns })
        assertEquals("New question", messages.last().text())
    }

    @Test
    fun openingTurnsStayWholeWhenTheyFit() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList(), maxMessages = 4)
        brain.seed((1..400).map { Turn("Line ${it} is said a bit longer to take up budget", "Reply ${it}", "desk") })
        brain.reply("Hmm", Recorder())
        val lines = ContextBuilder.bodyOf(model.seen.single().last())!!.lines().drop(1)
        val head = (1..LlmBrain.FOLDED_HEAD_TURNS).flatMap { listOf("The user said: Line ${it} is said a bit longer to take up budget", "Ezer replied: Reply ${it}") }
        assertEquals(head, lines.take(head.size))
        assertTrue(lines[head.size], lines[head.size].endsWith("turns in between are left out.)"))
    }

    @Test
    fun backgroundIsTrailingNoteNotSystemNorHistory() = runBlocking {
        val model = FakeModel()
        val asked = mutableListOf<String>()
        var version = 0
        val background = DeskBackground { last -> asked += last; "BOARD v${++version}" }
        val brain = LlmBrain(model, "rules", emptyList(), background = background)
        brain.reply("Book Japanese food", Recorder())
        brain.notice("Task A started", Recorder())
        brain.reply("What time?", Recorder())

        assertEquals(listOf("rules", "rules", "rules"), model.systems)
        assertEquals(listOf("Book Japanese food", "Book Japanese food", "What time?"), asked)
        model.seen.forEachIndexed { i, messages ->
            val last = messages.last()
            assertEquals(Role.User, last.role)
            assertEquals(Author.Ezer, last.author)
            assertTrue(last.uncached)
            assertTrue(last.text().startsWith(LlmBrain.BACKGROUND_PREFIX))
            assertTrue(last.text().endsWith("BOARD v${i + 1}"))
            messages.dropLast(1).forEach { assertFalse(it.text().contains("BOARD")); assertFalse(it.uncached) }
        }
        assertEquals(model.seen[0].dropLast(1), model.seen[1].take(model.seen[0].size - 1))
    }

    @Test
    fun noBackgroundKeepsSystemAsIs() = runBlocking {
        val model = FakeModel()
        LlmBrain(model, "rules", emptyList(), background = DeskBackground { null }).reply("Are you there", Recorder())
        LlmBrain(model, "rules", emptyList()).reply("Are you there", Recorder())
        assertEquals(listOf("rules", "rules"), model.systems)
        assertEquals(listOf(listOf("Are you there"), listOf("Are you there")), model.seen.map { m -> m.map { it.text() } })
    }

    @Test
    fun backgroundWithoutUserTurnGetsEmptyText() = runBlocking {
        val model = FakeModel()
        val asked = mutableListOf<String>()
        LlmBrain(model, "rules", emptyList(), background = DeskBackground { asked += it; null }).notice("Task A started", Recorder())
        assertEquals(listOf(""), asked)
    }

    @Test
    fun throwingBackgroundDoesNotFailReply() = runBlocking {
        val model = FakeModel()
        val said = Recorder()
        val logged = mutableListOf<String>()
        LlmBrain(model, "rules", emptyList(), background = DeskBackground { error("board broke") }, log = { logged += it })
            .reply("Are you there", said)
        assertEquals("OK", said.said.toString())
        assertTrue(logged.single().contains("board broke"))
        assertEquals(listOf(listOf("Are you there")), model.seen.map { m -> m.map { it.text() } })
    }

    @Test
    fun meteredReplyWithBackgroundAndToolCallRecordsTokensAndComposition() = runBlocking {
        var call = 0
        val inner = object : StreamingChatModel {
            override val name = "desk-main"
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 32_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) = error("unused")
            override suspend fun completeStreaming(
                system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
            ): ModelReply = when (++call) {
                1 -> ModelReply(
                    listOf(Part.ToolCall("c1", "desk_dispatch", """{"words":"Check the weather"}""")),
                    StopReason.ToolUse, Usage(100, 15, 60, cacheReported = true),
                )
                else -> {
                    onText("OK, checking.")
                    ModelReply(listOf(Part.Text("OK, checking.")), StopReason.EndTurn, Usage(150, 20, 120, cacheReported = true))
                }
            }
        }.metered(UsageSource("p1", "Provider", "desk-main", UsagePurpose.Main), UsageSink { _, _ -> })
        val background = DeskBackground {
            "${DeskBackground.TASKS_HEADING}\n- child-1: running\n\n${DeskBackground.MEMORY_HEADING}\nUser likes tea"
        }
        val tool = ToolSpec("desk_dispatch", "Dispatch background work", "{}")
        var totals = ConversationUsage()
        val meter = ConversationMeter { change -> totals = change(totals) }
        val ctx = object : ReplyContext {
            override suspend fun say(delta: String) {}
            override suspend fun callTool(name: String, arguments: JsonObject): JsonObject =
                buildJsonObject { put("status", "started") }
        }

        withContext(meter) {
            LlmBrain(inner, "You are Ezer", listOf(tool), background = background).reply("Check the weather for me", ctx)
        }

        assertEquals(250L, totals.input)
        assertEquals(35L, totals.output)
        assertEquals(180L, totals.cached)
        assertEquals(250L, totals.cacheReportedInput)
        val latest = totals.latest!!
        assertEquals("desk-main", latest.model)
        assertEquals(2, latest.step)
        assertEquals(32_000, latest.window)
        assertTrue(latest.instructions > 0)
        assertTrue(latest.dialogue > 0)
        assertTrue(latest.references > 0)
        assertTrue(latest.runtime > 0)
        assertTrue(latest.toolsAndMedia > 0)
    }

    @Test
    fun noticeLateResultAndRecordRequestFlagClassifyAndRespectSetting() = runBlocking {
        val plain = object : ChatModel {
            override val name = "plain-desk"
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 16_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) =
                ModelReply(listOf(Part.Text("Got it")), StopReason.EndTurn, Usage(80, 10, 40, cacheReported = true))
        }.metered(UsageSource("p1", "Provider", "plain-desk", UsagePurpose.Main), UsageSink { _, _ -> })
        var totals = ConversationUsage()
        val meter = ConversationMeter { change -> totals = change(totals) }

        withContext(meter) {
            LlmBrain(plain, "rules", emptyList(), recordRequest = false).reply("Hello", Recorder())
            assertEquals(80L, totals.input)
            assertEquals(10L, totals.output)
            assertNull(totals.latest)

            LlmBrain(plain, "rules", emptyList()).notice("Task A failed", Recorder())
            val noticeSnap = totals.latest!!
            assertEquals("plain-desk", noticeSnap.model)
            assertEquals(1, noticeSnap.step)
            assertEquals(16_000, noticeSnap.window)
            assertTrue(noticeSnap.runtime > 0)
            assertEquals(0L, noticeSnap.references)
            assertEquals(0L, noticeSnap.toolsAndMedia)

            LlmBrain(plain, "rules", emptyList()).lateResult("desk_dispatch", buildJsonObject { put("status", "ok") }, Recorder())
            assertTrue(totals.latest!!.toolsAndMedia > 0)
        }
    }

    
    private class Scripted(vararg val replies: List<Part>) : ChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8000, reasoning = false)
        val seen = mutableListOf<List<Message>>()
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            seen += messages
            return ModelReply(replies[minOf(seen.size - 1, replies.size - 1)], StopReason.EndTurn, null)
        }
    }

    
    private class Judge(val verdict: String) : ChatModel {
        override val capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 8000, reasoning = false)
        var asked = 0
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            asked++
            return ModelReply(listOf(Part.Text(verdict)), StopReason.EndTurn, null)
        }
    }

    private class ToolRecorder : ReplyContext {
        val said = StringBuilder()
        val calls = mutableListOf<String>()
        
        val rounds = mutableListOf<String>()
        var round = 0
        override suspend fun nextRound() { round++ }
        override suspend fun say(delta: String) { said.append(delta); rounds += "$round:$delta" }
        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject {
            calls += name
            return buildJsonObject { put("status", "started"); put("task_id", "t1") }
        }
    }

    private val deskTools = listOf(ToolSpec(DeskTools.DISPATCH, "start work", "{}"))
    private val promise = listOf(Part.Text("OK, I will open it and handle it now."))
    private val dispatch = listOf(Part.ToolCall("c1", DeskTools.DISPATCH, """{"words":"Open it","title":"Handle it"}"""))

    @Test
    fun everyRoundAfterToolResultsIsMarked() = runBlocking {
        val model = Scripted(listOf(Part.Text("I will carry on with it.")) + listOf(Part.ToolCall("c1", DeskTools.READ_RESULT, "{}")), listOf(Part.Text("It has started.")))
        val ctx = ToolRecorder()
        LlmBrain(model, "rules", deskTools).reply("Look at my profile page", ctx)
        assertEquals(listOf("0:I will carry on with it.", "1:It has started."), ctx.rounds)
    }

    /** One more request could only fail, or report work as done that has just begun. */
    @Test
    fun aReplyThatSpokeAndStartedItsWorkAsksNoMore() = runBlocking {
        val model = Scripted(listOf(Part.Text("I will open it.")) + dispatch, listOf(Part.Text("I have opened it.")))
        val ctx = ToolRecorder()
        val brain = LlmBrain(model, "rules", deskTools)
        brain.reply("Open it", ctx)
        assertEquals("I will open it.", ctx.said.toString())
        assertEquals(1, model.seen.size)

        brain.reply("Thanks", ctx)
        val next = model.seen[1]
        assertEquals(listOf(Role.User, Role.Assistant, Role.Tool, Role.Assistant, Role.User), next.map { it.role })
        assertTrue(next[1].parts.all { it is Part.ToolCall })
        assertEquals("I will open it.", next[3].text())
    }

    @Test
    fun workThatCouldNotStartOrLacksItsResultIsTalkedAbout() = runBlocking {
        for (result in listOf("""{"status":"failed","reason":"busy"}""", """{"status":"started","task_id":"t1","result_of":"not_found"}""", """{"status":"already_dispatched"}""")) {
            val model = Scripted(listOf(Part.Text("I will open it.")) + dispatch, listOf(Part.Text("That did not work.")))
            val said = StringBuilder()
            LlmBrain(model, "rules", deskTools).reply("Open it", object : ReplyContext {
                override suspend fun say(delta: String) { said.append(delta) }
                override suspend fun callTool(name: String, arguments: JsonObject) = kotlinx.serialization.json.Json.parseToJsonElement(result) as JsonObject
            })
            assertEquals(result, 2, model.seen.size)
            assertTrue(said.endsWith("That did not work."))
        }
    }

    @Test
    fun promiseWithoutStartingIsSentBackOnceAndThenStarted() = runBlocking {
        val model = Scripted(promise, dispatch, listOf(Part.Text("")))
        val ctx = ToolRecorder()
        LlmBrain(model, "rules", deskTools, judge = Judge("STARTED_NOTHING")).reply("Open it and do the thing above", ctx)
        assertEquals(listOf(DeskTools.DISPATCH), ctx.calls)
        val note = model.seen[1].last()
        assertEquals(Author.Ezer, note.author)
        assertEquals(LlmBrain.NOT_STARTED_NOTE, note.text())
        assertEquals("OK, I will open it and handle it now.", ctx.said.toString())
    }

    @Test
    fun repliesThatNeedNoWorkOrAlreadyStartedItAreLeftAlone() = runBlocking {
        val fine = Judge("FINE")
        val chat = Scripted(listOf(Part.Text("What should I send?")))
        LlmBrain(chat, "rules", deskTools, judge = fine).reply("Send Max a message", ToolRecorder())
        assertEquals(1, chat.seen.size)
        assertEquals(1, fine.asked)

        val strict = Judge("STARTED_NOTHING")
        val started = Scripted(dispatch, promise)
        LlmBrain(started, "rules", deskTools, judge = strict).reply("Open it", ToolRecorder())
        assertEquals(2, started.seen.size)
        assertEquals(0, strict.asked)

        val noticed = Scripted(promise)
        LlmBrain(noticed, "rules", deskTools, judge = strict).notice("Task A finished", ToolRecorder())
        assertEquals(1, noticed.seen.size)
        assertEquals(0, strict.asked)
    }

    @Test
    fun deskThatCannotStartWorkIsNotJudged() = runBlocking {
        val strict = Judge("STARTED_NOTHING")
        val model = Scripted(promise)
        LlmBrain(model, "rules", listOf(ToolSpec("ask_owner", "ask", "{}")), judge = strict).reply("Ask the owner for me", ToolRecorder())
        assertEquals(1, model.seen.size)
        assertEquals(0, strict.asked)
    }
}
