package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.agent.context.ContextBuilder
import com.shlok.ezer.core.engine.agent.context.ContextCompressor
import com.shlok.ezer.core.engine.agent.context.ContextKind
import com.shlok.ezer.core.engine.agent.context.Conversation
import com.shlok.ezer.core.engine.agent.talk.AttachedPage
import com.shlok.ezer.core.engine.agent.talk.AttachmentLines
import com.shlok.ezer.core.engine.agent.talk.NoticeTurn
import com.shlok.ezer.core.engine.agent.talk.QuoteMessage
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.memory.MemoryKind
import com.shlok.ezer.core.engine.memory.MemorySource
import com.shlok.ezer.core.engine.memory.UserUtterances
import com.shlok.ezer.core.engine.memory.finishReply
import com.shlok.ezer.core.engine.memory.memStore
import com.shlok.ezer.core.engine.proactive.ObservedContext
import com.shlok.ezer.core.engine.run.RunInbox
import com.shlok.ezer.core.engine.web.FakeWebPort
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunInput
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.testing.TOOLS
import com.shlok.ezer.core.tool.FakeScreen
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentLoopMemoryTest {
    private val manual = MemorySource("manual", atMs = 1)
    private fun Message.text() = plainText()

    private fun store() = memStore().apply {
        add(MemoryKind.preference, "User orders takeout without cilantro", listOf("takeout"), manual).getOrThrow()
        add(MemoryKind.fact, "User's office is in Midtown", listOf("office"), manual).getOrThrow()
    }

    @Test fun blockInsertedBeforeTaskAfterContext() {
        val s = store()
        val model = FakeModel(finishReply)
        runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s)
                .run("Order me some takeout", listOf(Turn("Check the weather", "Sunny", "succeeded")))
        }
        val msgs = model.requests.first().withoutRuntime().map { it.text() }
        assertTrue(msgs[0].startsWith(Conversation.HEADER))
        assertTrue(msgs[1].startsWith("Memories about the user"))
        assertTrue(msgs[1].contains("User orders takeout without cilantro"))
        assertTrue(msgs[1].contains("Midtown"))
        assertEquals("Order me some takeout", msgs[2])
    }

    @Test fun unrelatedMemoryStillInjectedInFullMode() {
        val s = store()
        val model = FakeModel(finishReply)
        val loop = AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s)
        runBlocking { loop.run("Check tomorrow's weather") }
        val msgs = model.requests.first().withoutRuntime().map { it.text() }
        assertTrue(msgs[0].startsWith("Memories about the user"))
        assertEquals("Check tomorrow's weather", msgs[1])
        assertEquals(s.items.value.map { it.id }, loop.usedMemoryIds)
        assertTrue(s.items.value.all { it.useCount == 1 })
    }

    @Test fun usedIdsRecordedAndMarked() {
        val s = store()
        val events = mutableListOf<RunEvent>()
        val loop = AgentLoop(FakeModel(finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", sink = object : RunSink { override fun event(e: RunEvent) { events += e } }, memory = s)
        runBlocking { loop.run("Order me some takeout") }
        val ids = s.items.value.map { it.id }
        assertEquals(ids, loop.usedMemoryIds)
        assertTrue(s.items.value.all { it.useCount == 1 })
        assertEquals(listOf(ids), events.filterIsInstance<RunEvent.MemoryUsed>().map { it.ids })
    }

    @Test fun savingAMemoryIsNotStrippedAsDiscussion() {
        val s = store()
        val said = UserUtterances()
        val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
            """{"kind":"preference","content":"User wants short answers","quote":"Keep answers short"}""")), StopReason.ToolUse, null)
        val model = FakeModel(save, finishReply)
        runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = said), "B", memory = s)
                .run("Sum it up yourself: Keep answers short from now on, save it to memory")
        }
        assertTrue("Saved it", "User wants short answers" in s.items.value.map { it.content })
        val result = model.requests[1].last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().single().content
        assertTrue(result, "\"ok\":true" in result)
    }

    @Test fun endNotDoneRightAfterAChangeIsQuestionedOnce() {
        val s = store()
        val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
            """{"kind":"preference","content":"User wants short answers","quote":"Keep answers short"}""")), StopReason.ToolUse, null)
        val end1 = ModelReply(listOf(Part.ToolCall("c2", "end_not_done", """{"message":"Noted, task complete"}""")), StopReason.ToolUse, null)
        val model = FakeModel(save, end1, com.shlok.ezer.core.testing.answerReply("Noted"))
        val end = runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s).run("Keep answers short from now on, remember that")
        }
        assertTrue(end.toString(), end is com.shlok.ezer.core.agent.TaskState.Succeeded)
        val notice = com.shlok.ezer.core.engine.prompt.Feedback["loop.end_not_done_after_change"]
        assertTrue(model.requests[2].flatMap { it.parts }.filterIsInstance<Part.Text>().any { notice in it.text })
    }

    @Test fun endNotDoneAfterAScreenTapEndsAtOnce() {
        val tap = ModelReply(listOf(Part.ToolCall("c1", "phone_tap", """{"x":500,"y":500}""")), StopReason.ToolUse, null)
        val end1 = ModelReply(listOf(Part.ToolCall("c2", "end_not_done", """{"message":"That setting does not exist"}""")), StopReason.ToolUse, null)
        val model = FakeModel(tap, end1)
        val end = runBlocking { AgentLoop(model, toolDispatcher(FakeScreen()), "B").run("Open that setting") }
        val tapped = model.requests[1].last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().single().content
        assertTrue(tapped, "\"ok\":true" in tapped)
        assertTrue(end.toString(), end is com.shlok.ezer.core.agent.TaskState.Failed)
        assertEquals(2, model.requests.size)
    }

    @Test fun editingAMemoryIsNotStrippedAsDiscussion() {
        val s = store()
        val target = s.items.value.first { "cilantro" in it.content }
        val search = ModelReply(listOf(Part.ToolCall("c1", "memory_search", """{"query":"takeout"}""")), StopReason.ToolUse, null)
        val edit = ModelReply(listOf(Part.ToolCall("c2", "memory_edit",
            """{"op":"delete","id":"${target.id}","quote":"Delete the takeout memory"}""")), StopReason.ToolUse, null)
        val model = FakeModel(search, edit, finishReply)
        runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s)
                .run("Delete the takeout memory")
        }
        val found = model.requests[1].last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().single().content
        val result = model.requests[2].last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().single().content
        assertTrue("$found -> $result", "\"ok\":true" in result)
        assertTrue(s.items.value.none { it.id == target.id && it.status == com.shlok.ezer.core.engine.memory.MemoryStatus.active })
    }

    @Test fun aDeleteProposedDuringADiscussionIsNotCarriedOut() {
        val s = store()
        val target = s.items.value.first { "cilantro" in it.content }
        val search = ModelReply(listOf(Part.ToolCall("c1", "memory_search", """{"query":"takeout"}""")), StopReason.ToolUse, null)
        val edit = ModelReply(listOf(Part.ToolCall("c2", "memory_edit",
            """{"op":"delete","id":"${target.id}","quote":"delete the takeout memory"}""")), StopReason.ToolUse, null)
        val model = FakeModel(search, edit, finishReply, finishReply)
        val events = mutableListOf<RunEvent>()
        val end = runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s,
                sink = object : RunSink { override fun event(e: RunEvent) { events += e } })
                .run("If I said delete the takeout memory, how would you handle it? Explain first, do not do it.")
        }
        assertTrue(end.toString(), end is com.shlok.ezer.core.agent.TaskState.Succeeded)
        assertTrue(events.filterIsInstance<RunEvent.ToolResult>().single { it.tool == "memory_edit" }.resultJson.contains("edit_not_requested"))
        assertTrue("That one is still there", s.items.value.any { it.id == target.id && it.status == com.shlok.ezer.core.engine.memory.MemoryStatus.active })
    }

    @Test fun severalRefusedSavesDoNotStopTheRunAsFailed() {
        val s = store()
        val before = s.items.value.size
        fun save(id: String, content: String, quote: String) = ModelReply(listOf(Part.ToolCall(id, "memory_save",
            """{"kind":"preference","content":"$content","quote":"$quote"}""")), StopReason.ToolUse, null)
        val model = FakeModel(
            save("c1", "User wants short answers", "Keep answers short"),
            save("c2", "User usually writes scripts in Python", "Keep answers short"),
            save("c3", "User lives at 100 Midtown Road", "Keep answers short"),
            save("c4", "User gets up at 7 every day", "Keep answers short"),
            save("c5", "User likes tea", "The screen says likes tea"),
            finishReply,
        )
        val end = runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s)
                .run("Keep answers short from now on; sum up a few other things yourself and save them to memory")
        }
        assertTrue(end.toString(), end is com.shlok.ezer.core.agent.TaskState.Succeeded)
        assertEquals("Only that one was saved", before + 1, s.items.value.size)
        assertEquals(6, model.requests.size)
    }

    @Test fun aLongRunOfRefusedSavesStillEnds() {
        val s = store()
        val before = s.items.value.size
        val calls = (1..10).map { i ->
            ModelReply(listOf(Part.ToolCall("r$i", "memory_save",
                """{"kind":"fact","content":"User lives at ${100 + i} Midtown Road","quote":"Keep answers short"}""")), StopReason.ToolUse, null)
        }
        val model = FakeModel(*(calls + finishReply).toTypedArray())
        val end = runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s)
                .run("Keep answers short from now on; sum up a few other things yourself and save them to memory")
        }
        assertTrue(end.toString(), end is com.shlok.ezer.core.agent.TaskState.Succeeded)
        assertEquals(11, model.requests.size)
        assertEquals(before, s.items.value.size)
    }

    @Test fun aBatchOfOwnConclusionsIsSavedWhenAllowed() {
        val s = memStore(inferenceAllowed = { true })
        val calls = (1..10).map { i ->
            ModelReply(listOf(Part.ToolCall("i$i", "memory_save",
                """{"kind":"fact","content":"User goes to ${100 + i} Midtown Road $i times a week","quote":"Sum up a few things yourself and save them to memory"}""")), StopReason.ToolUse, null)
        }
        val model = FakeModel(*(calls + finishReply).toTypedArray())
        val end = runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s)
                .run("Look at today's messages and work out what kind of person I am. Sum up a few things yourself and save them to memory")
        }
        assertTrue(end.toString(), end is com.shlok.ezer.core.agent.TaskState.Succeeded)
        assertEquals(10, s.items.value.size)
        assertTrue(s.items.value.all { it.source.type == com.shlok.ezer.core.engine.memory.MemoryContext.INFERRED })
    }

    @Test fun aRunThatFindsAnInferredMemoryFinishesNormally() {
        val s = memStore()
        s.add(MemoryKind.fact, "User often orders from that place on Midtown Road", listOf("takeout"),
            MemorySource(com.shlok.ezer.core.engine.memory.MemoryContext.INFERRED, "Sum up a few things yourself and save them to memory", atMs = 1)).getOrThrow()
        val events = mutableListOf<RunEvent>()
        val model = FakeModel(
            ModelReply(listOf(Part.ToolCall("s1", "memory_search", """{"query":"takeout"}""")), StopReason.ToolUse, null),
            finishReply,
        )
        val end = runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B",
                sink = object : RunSink { override fun event(e: RunEvent) { events += e } }, memory = s).run("Which takeout place do I usually order from")
        }
        assertTrue(end.toString(), end is com.shlok.ezer.core.agent.TaskState.Succeeded)
        val seen = events.filterIsInstance<RunEvent.Observed>().single { "Midtown Road" in it.text }
        assertEquals("fact", seen.kind)
        assertTrue("not said by the user" in seen.text)
        assertTrue(events.filterIsInstance<RunEvent.ToolResult>().single { it.tool == "memory_search" }.resultJson.contains("\"inferred\":true"))
        assertTrue(model.requests.first().joinToString("\n") { it.plainText() }.contains("the user did not say this"))
    }

    @Test fun theSameRefusedSaveRepeatedIsStoppedByTheFailureGuard() {
        val s = memStore()
        val same = ModelReply(listOf(Part.ToolCall("r", "memory_save",
            """{"kind":"fact","content":"User lives at 100 Midtown Road","quote":"Keep answers short"}""")), StopReason.ToolUse, null)
        val model = FakeModel(*(List(100) { same } + finishReply).toTypedArray())
        val end = runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s,
                maxSteps = AgentLoop.UNLIMITED_STEPS).run("Keep answers short from now on")
        }
        assertTrue(end.toString(), end is com.shlok.ezer.core.agent.TaskState.Failed)
        assertTrue(end.toString(), "too_many_failures" in end.toString())
        assertTrue("Did not keep spinning: ${model.requests.size}", model.requests.size <= 6)
        assertTrue(s.items.value.isEmpty())
    }

    @Test fun endlessDistinctRefusedSavesAreStoppedToo() {
        val s = memStore()
        val calls = (1..100).map { i ->
            ModelReply(listOf(Part.ToolCall("r$i", "memory_save",
                """{"kind":"fact","content":"User lives at ${100 + i} Midtown Road","quote":"Keep answers short"}""")), StopReason.ToolUse, null)
        }
        val model = FakeModel(*(calls + finishReply).toTypedArray())
        val end = runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s,
                maxSteps = AgentLoop.UNLIMITED_STEPS).run("Keep answers short from now on; sum up a few other things yourself and save them to memory")
        }
        assertTrue(end.toString(), end is com.shlok.ezer.core.agent.TaskState.Failed)
        val limit = com.shlok.ezer.core.tool.MAX_QUIET_MEMORY_REFUSALS
        assertTrue("${model.requests.size}", model.requests.size in (limit + 3)..(limit + 5))
    }

    @Test fun pageDescriptionIsNotTheUserWords() {
        val s = store()
        val said = UserUtterances()
        val page = AttachedPage.Page("https://shop.example.com/address", "Shipping address is 8 Happy Road - Address management", "Default address 8 Happy Road")
        val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
            """{"kind":"fact","content":"The user's shipping address is 8 Happy Road","quote":"Shipping address is 8 Happy Road"}""")), StopReason.ToolUse, null)
        val model = FakeModel(save, finishReply)
        runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = said, web = FakeWebPort()), "B", memory = s)
                .run(AttachedPage.compose(page, "Is the address on this page right"))
        }
        val result = model.requests[1].last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().single().content
        assertTrue(result, "quote_not_from_user" in result)
        assertTrue(s.items.value.none { "Happy Road" in it.content })
        assertEquals(listOf("Is the address on this page right"), said.all)
    }

    @Test fun pageSteerAddsOnlyTheTypedWords() = runBlocking {
        assertEquals(listOf("Is the address on this page right", "Change it to this"), saidWithPageSteer("Change it to this"))
    }

    @Test fun selectionOnlySteerAddsNothing() = runBlocking {
        assertEquals(listOf("Is the address on this page right"), saidWithPageSteer(""))
    }

    @Test fun pageAnswerAddsOnlyTheTypedWords() = runBlocking {
        val s = store()
        val said = UserUtterances()
        val page = AttachedPage.Page("https://shop.example.com/address", "Shipping address is 8 Happy Road - Address management")
        val ask = ModelReply(listOf(Part.ToolCall("q1", "ask_user", """{"prompt":"Which address?"}""")), StopReason.ToolUse, null)
        val loop = AgentLoop(FakeModel(ask, finishReply, finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = said, web = FakeWebPort()), "B", memory = s)
        val run = async { loop.run(AttachedPage.compose(page, "Is the address on this page right")) }
        withTimeout(5_000) { loop.state.first { it is TaskState.WaitingInput } }
        assertTrue(loop.answerInput(AttachedPage.compose(page.copy(selection = "Default address 8 Happy Road"), "This one")))
        run.await()
        assertEquals(listOf("Is the address on this page right", "This one"), said.all)
    }

    
    private suspend fun saidWithPageSteer(words: String): List<String> {
        val s = store()
        val said = UserUtterances()
        val page = AttachedPage.Page("https://shop.example.com/address", "Shipping address is 8 Happy Road - Address management")
        val inbox = RunInbox().apply { send(RunInput.Steer("m1", AttachedPage.compose(page.copy(selection = "Default address 8 Happy Road"), words))) }
        AgentLoop(FakeModel(finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = said, web = FakeWebPort()), "B", memory = s)
            .run(RunSpec(RunId("r1"), AttachedPage.compose(page, "Is the address on this page right"), "thread-1"), inbox)
        return said.all
    }

    @Test fun quotedReplyIsNotTheUserWords() {
        val s = store()
        val said = UserUtterances()
        val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
            """{"kind":"fact","content":"The user's shipping address is 8 Happy Road","quote":"Shipping address is 8 Happy Road"}""")), StopReason.ToolUse, null)
        val model = FakeModel(save, finishReply)
        runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = said), "B", memory = s)
                .run(QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Ezer, EZER_ADDRESS), "Is this address right"))
        }
        val result = model.requests[1].last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().single().content
        assertTrue(result, "quote_not_from_user" in result)
        assertTrue(s.items.value.none { "Happy Road" in it.content })
        assertEquals(listOf("Is this address right"), said.all)
    }

    @Test fun ownQuoteIsTheUserWords() {
        val s = store()
        val said = UserUtterances()
        val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
            """{"kind":"fact","content":"The user's cat is called Mochi","quote":"My cat is called Mochi"}""")), StopReason.ToolUse, null)
        runBlocking {
            AgentLoop(FakeModel(save, finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = said), "B", memory = s)
                .run(QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.You, "My cat is called Mochi"), "Note this down"))
        }
        assertTrue(s.items.value.any { it.content == "The user's cat is called Mochi" })
        assertEquals(listOf("My cat is called Mochi\nNote this down"), said.all)
    }

    @Test fun attachmentLinesAreNotTheUserWords() {
        val s = store()
        val said = UserUtterances()
        runBlocking {
            AgentLoop(FakeModel(finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = said), "B", memory = s)
                .run(AttachmentLines.compose("Sum it up", listOf("/workspace/inbox/Quarterly_Financial_Report_Final_v2.pdf" to "2 KB")))
        }
        assertEquals(listOf("Sum it up"), said.all)
    }

    @Test fun quotedSteerAddsOnlyTheTypedWords() = runBlocking {
        val s = store()
        val said = UserUtterances()
        val inbox = RunInbox().apply { send(RunInput.Steer("m1", QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Ezer, EZER_ADDRESS), "Switch to this"))) }
        AgentLoop(FakeModel(finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = said), "B", memory = s)
            .run(RunSpec(RunId("r1"), "Place the order for me", "thread-1"), inbox)
        assertEquals(listOf("Place the order for me", "Switch to this"), said.all)
    }

    @Test fun quotedAnswerAddsOnlyTheTypedWords() = runBlocking {
        val s = store()
        val said = UserUtterances()
        val ask = ModelReply(listOf(Part.ToolCall("q1", "ask_user", """{"prompt":"Deliver to which address?"}""")), StopReason.ToolUse, null)
        val loop = AgentLoop(FakeModel(ask, finishReply, finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = said), "B", memory = s)
        val run = async { loop.run("Place the order for me") }
        withTimeout(5_000) { loop.state.first { it is TaskState.WaitingInput } }
        assertTrue(loop.answerInput(QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Ezer, EZER_ADDRESS), "This one")))
        run.await()
        assertEquals(listOf("Place the order for me", "This one"), said.all)
    }

    @Test fun previousConfirmationToAdjacentSuggestionCanBeQuoted() {
        val s = memStore()
        val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
            """{"kind":"preference","content":"The user wants the assistant's nickname to be Sage","quote":"OK, Sage"}""")), StopReason.ToolUse, null)
        val prior = listOf(
            Turn("Give me a nickname", "How about calling me \"Sage\"?", "succeeded"),
            Turn("OK, Sage", "OK", "succeeded"),
        )
        runBlocking {
            AgentLoop(FakeModel(save, finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s)
                .run("You can add it to yourself", prior)
        }
        assertEquals(listOf("The user wants the assistant's nickname to be Sage"), s.items.value.map { it.content })
        assertEquals("OK, Sage", s.items.value.single().source.quote)
    }

    @Test fun earlierUserWordsCanBeQuoted() {
        val prior = listOf(Turn("I live at 100 Midtown Road", "OK", "succeeded"), Turn("Let's talk about something else first", "OK", "succeeded"))
        val s = memStore()
        val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
            """{"kind":"fact","content":"User lives at 100 Midtown Road","quote":"I live at 100 Midtown Road"}""")), StopReason.ToolUse, null)
        runBlocking {
            AgentLoop(FakeModel(save, finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s)
                .run("Remember the address from before", prior)
        }
        assertEquals(listOf("User lives at 100 Midtown Road"), s.items.value.map { it.content })
    }

    @Test fun deskConversationWordsCountToo() {
        val s = memStore()
        val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
            """{"kind":"fact","content":"The user's office is at 200 Main Street","quote":"Remember that address from before is my office"}""")), StopReason.ToolUse, null)
        runBlocking {
            AgentLoop(FakeModel(save, finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s,
                deskWords = listOf("Is 200 Main Street far from Central Square")).run("Remember that address from before is my office")
        }
        assertEquals(listOf("The user's office is at 200 Main Street"), s.items.value.map { it.content })
    }

    @Test fun assistantWordsAreNotQuotes() {
        val prior = listOf(
            Turn("Give me a nickname", "How about calling me \"Sage\"?", "succeeded"),
            Turn("OK, Sage", "OK", "succeeded"),
            Turn("Let's talk about something else first", "OK", "succeeded"),
        )
        for (quote in listOf("How about calling me \"Sage\"")) {
            val s = memStore()
            val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
                """{"kind":"preference","content":"The user wants the assistant's nickname to be Sage","quote":"$quote"}""")), StopReason.ToolUse, null)
            runBlocking {
                AgentLoop(FakeModel(save, finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s)
                    .run("You can add it to yourself", prior)
            }
            assertTrue(quote, s.items.value.isEmpty())
        }
    }

    @Test fun forgedQuoteRejected() {
        val cases = listOf(
            listOf(
                Turn("Give me a nickname", "How about calling me \"Sage\"?", "succeeded"),
                Turn("OK, Sage", "OK", "succeeded"),
            ) to "OK, Sage, and remember my home is 100 Midtown Road",
        )
        for ((prior, quote) in cases) {
            val s = memStore()
            val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
                """{"kind":"preference","content":"The user wants the assistant's nickname to be Sage","quote":"$quote"}""")), StopReason.ToolUse, null)
            runBlocking {
                AgentLoop(FakeModel(save, finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s)
                    .run("You can add it to yourself", prior)
            }
            assertTrue(quote, s.items.value.isEmpty())
        }
    }

    @Test fun previousConversationQuoteIsCleared() = runBlocking {
        val s = memStore()
        val said = UserUtterances()
        AgentLoop(FakeModel(finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = said), "B", memory = s)
            .run("OK, Sage", listOf(Turn("Give me a nickname", "How about calling me \"Sage\"?", "succeeded")))
        val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
            """{"kind":"preference","content":"The user wants the assistant's nickname to be Sage","quote":"OK, Sage"}""")), StopReason.ToolUse, null)
        AgentLoop(FakeModel(save, finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = said), "B", memory = s)
            .run("You can add it to yourself")
        assertTrue(s.items.value.isEmpty())
        assertEquals(listOf("You can add it to yourself"), said.all)
    }

    @Test fun disabledMeansNoBlockNoTools() {
        val s = store()
        val model = FakeModel(finishReply)
        val loop = AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = null)
        runBlocking { loop.run("Order me some takeout") }
        assertEquals(listOf("Order me some takeout"), model.requests.first().withoutRuntime().map { it.text() })
        assertFalse(model.offeredTools.first().any { it.startsWith("memory_") })
        assertTrue(loop.usedMemoryIds.isEmpty())
    }

    private companion object {
        
        const val EZER_ADDRESS = "Your usual shipping address is 8 Happy Road"
    }

    @Test fun observedContextRidesIntoTheTaskSeparately() {
        val model = FakeModel(finishReply)
        runBlocking { AgentLoop(model, toolDispatcher(FakeScreen()), "B", observed = "Today so far:\n- Ms. Wang says there is a meeting tomorrow").run("Order me some takeout") }
        val first = model.requests.first().withoutRuntime()
        assertEquals(listOf(ContextKind.Observed, null), first.map { ContextBuilder.kindOf(it) })
        assertEquals(listOf("Today so far:\n- Ms. Wang says there is a meeting tomorrow", "Order me some takeout"), first.map { it.text() })
        val plain = FakeModel(finishReply)
        runBlocking { AgentLoop(plain, toolDispatcher(FakeScreen()), "B").run("Order me some takeout") }
        assertEquals(listOf("Order me some takeout"), plain.requests.first().withoutRuntime().map { it.text() })
    }

    @Test fun deskNoteNeverEntersUserUtterances() {
        val model = FakeModel(finishReply)
        val said = UserUtterances()
        runBlocking { AgentLoop(model, toolDispatcher(FakeScreen(), utterances = said), "B", deskNote = "Front desk note: the user wants a window seat").run("Book me a ticket for tomorrow morning") }
        val first = model.requests.first().withoutRuntime()
        assertEquals(listOf(ContextKind.DeskNote, null), first.map { ContextBuilder.kindOf(it) })
        assertEquals(listOf("Book me a ticket for tomorrow morning"), said.all)
        assertTrue(said.all.none { "window seat" in it })
    }

    @Test fun observedContextIsNotAQuote() {
        val prior = listOf(
            Turn("Give me a nickname", "How about calling me \"Sage\"?", "succeeded"),
            Turn("OK, sounds good", "OK", "succeeded"),
        )
        val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
            """{"kind":"preference","content":"The user's colleague is Ms. Wang","quote":"Ms. Wang says there is a meeting tomorrow"}""")), StopReason.ToolUse, null)
        val s = memStore()
        runBlocking {
            AgentLoop(FakeModel(save, finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s,
                observed = "Today so far:\n- Ms. Wang says there is a meeting tomorrow").run("You can add it to yourself", prior)
        }
        assertTrue(s.items.value.isEmpty())
    }

    @Test fun carryingObservedContextIsRecordedWithoutItsText() {
        fun run(observed: String?): Pair<AgentLoop, List<RunEvent>> {
            val events = mutableListOf<RunEvent>()
            val agent = AgentLoop(FakeModel(finishReply), toolDispatcher(FakeScreen()), "B", observed = observed,
                sink = object : RunSink { override fun event(e: RunEvent) { events += e } })
            runBlocking { agent.run("Order me some takeout") }
            return agent to events
        }
        val text = "Today so far:\n- Ms. Wang says there is a meeting tomorrow"
        val (carried, events) = run(text)
        assertTrue(carried.carriedObserved)
        val mark = events.filterIsInstance<RunEvent.State>().single { it.name == ObservedContext.RUN_STATE }
        assertEquals(text.length.toString(), mark.detail)
        assertFalse("Ms. Wang" in RunEvent.encode(mark))
        val (plain, none) = run(null)
        assertFalse(plain.carriedObserved)
        assertTrue(none.filterIsInstance<RunEvent.State>().none { it.name == ObservedContext.RUN_STATE })
    }
}

class MemoryBlockCompressionTest {
    @Test fun memoryBlockSurvivesAggressiveCompression() {
        val block = Message(Role.User, listOf(Part.Text("Memories about the user (things the user told you; may be out of date; when they conflict with what the user says now, follow what they say now):\n1. User orders takeout without cilantro")), Author.Ezer)
        val history = mutableListOf(block, Message(Role.User, listOf(Part.Text("Order me some takeout")), Author.Ezer))
        repeat(30) { i ->
            history += Message(Role.Assistant, listOf(Part.ToolCall("c$i", "phone_observe", "{}")), Author.Ezer)
            history += Message(Role.Tool, listOf(Part.ToolResult("c$i", "{\"ok\":true,\"x\":\"" + "v".repeat(500) + "\"}", false)), Author.Ezer)
        }
        val out = ContextCompressor(TOOLS).compress(history, contextTokens = 2_000, aggressive = true)
        assertTrue(out.foldedSteps > 0)
        assertEquals(block, out.messages.first())
    }

    @Test fun noticeTextIsNotAQuote() {
        val suggestion = "How about calling me \"Sage\"?"
        val notice = Turn("", "1. WhatsApp Alex Chen: $suggestion", "succeeded", runId = NoticeTurn.RUN_PREFIX + "n1")
        val cases = listOf(
            listOf(notice, Turn("OK, Sage", "OK", "succeeded")),
            listOf(notice, Turn("Give me a nickname", suggestion, "succeeded"), Turn("OK, Sage", "OK", "succeeded")),
        )
        for (prior in cases) {
            val s = memStore()
            val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
                """{"kind":"preference","content":"The user wants the assistant's nickname to be Sage","quote":"WhatsApp Alex Chen"}""")), StopReason.ToolUse, null)
            runBlocking {
                AgentLoop(FakeModel(save, finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s)
                    .run("You can add it to yourself", prior)
            }
            assertTrue(prior.size.toString(), s.items.value.isEmpty())
        }
    }
}
