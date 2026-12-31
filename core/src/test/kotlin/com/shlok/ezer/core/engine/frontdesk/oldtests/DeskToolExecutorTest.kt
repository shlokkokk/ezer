package com.shlok.ezer.core.engine.frontdesk.oldtests

import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.frontdesk.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskToolExecutorTest {
    
    private class FakePort : DeskTaskPort {
        data class Dispatch(val words: String, val note: String, val parent: String, val resultOf: String? = null)

        val dispatched = mutableListOf<Dispatch>()
        val steered = mutableListOf<Pair<String, String>>()
        val answered = mutableListOf<Pair<String, String>>()
        val cancelled = mutableListOf<String>()
        val states = HashMap<String, MutableStateFlow<TaskState>>()
        val positions = HashMap<String, Int>()
        var queueAt: Int? = null
        var accept = true

        override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?): DispatchOutcome {
            dispatched += Dispatch(words, note, parentConversation, resultOf)
            val id = "t${dispatched.size}"
            states[id] = MutableStateFlow(TaskState.Idle)
            return queueAt?.let { DispatchOutcome.Queued(id, it) } ?: DispatchOutcome.Started(id)
        }

        
        val withFiles = mutableListOf<Pair<String, String>>()

        override suspend fun dispatchWithFiles(parentConversation: String, prepare: suspend (child: String) -> String?): DispatchOutcome {
            val id = "f${withFiles.size + 1}"
            val words = prepare(id) ?: return DispatchOutcome.Failed("files_not_ready")
            withFiles += id to words
            states[id] = MutableStateFlow(TaskState.Idle)
            return queueAt?.let { DispatchOutcome.Queued(id, it) } ?: DispatchOutcome.Started(id)
        }

        override fun state(taskId: String): StateFlow<TaskState>? = states[taskId]
        override fun queuePosition(taskId: String): Int? = positions[taskId]
        override fun steer(taskId: String, words: String): Boolean = accept.also { steered += taskId to words }
        override fun answer(taskId: String, words: String): Boolean = accept.also { answered += taskId to words }
        override fun cancel(taskId: String): Boolean = accept.also { cancelled += taskId }

        
        val documents = HashMap<String, List<DeskDocument>>()
        override fun documents(taskId: String): List<DeskDocument> = documents[taskId].orEmpty()

        
        val names = HashMap<String, String>()
        override fun named(taskId: String, title: String) { names[taskId] = title }
    }

    private var now = 1_000_000L
    private val port = FakePort()
    private val ledger = DeskLedger()
    private val notified = mutableListOf<DeskTaskEntry>()
    
    private var said: (String) -> String? = { it }
    private var saidNow: (String) -> String? = { it }
    private val words = object : DeskWords {
        override fun said(fragment: String) = this@DeskToolExecutorTest.said(fragment)
        override fun saidNow(fragment: String) = this@DeskToolExecutorTest.saidNow(fragment)
    }

    private fun executor(words: DeskWords = this.words) = DeskToolExecutor(
        tasks = port, ledger = ledger, words = words, clock = { now },
        conversationId = "c1", onDispatched = { notified += it },
    )

    private fun args(vararg pairs: Pair<String, String>): JsonObject = buildJsonObject { pairs.forEach { (k, v) -> put(k, v) } }

    private fun run(name: String, vararg pairs: Pair<String, String>) =
        runBlocking { executor().execute(name, args(*pairs)) }

    private fun JsonObject.str(key: String) = get(key)?.jsonPrimitive?.content

    private fun dispatch(words: String = "Book a meeting room for tomorrow") =
        run(DeskTools.DISPATCH, "words" to words, "note" to "Around ten in the morning", "title" to "Book a meeting room")

    
    @Test
    fun dispatchKeepsAGoodNameAndRefusesAReplyAsAName() {
        run(DeskTools.DISPATCH, "words" to "Open Settings and check the battery", "title" to "Check battery")
        run(DeskTools.DISPATCH, "words" to "Open Settings and check storage", "title" to "Sorry, I cannot open the settings on your device directly, but I can tell you how to check it in Settings")
        assertEquals(listOf("Check battery", "Open Settings and check storage"), ledger.all().map { it.title })
        assertEquals(mapOf("t1" to "Check battery", "t2" to "Open Settings and check storage"), port.names)
    }

    @Test
    fun dispatchRejectsUnverifiedWords() {
        said = { null }
        val result = dispatch()
        assertEquals(buildJsonObject { put("status", "rejected"); put("reason", "words_not_verified") }, result)
        assertTrue(port.dispatched.isEmpty())
        assertTrue(ledger.all().isEmpty())
    }

    @Test
    fun dispatchPassesWordsAndNoteSeparately() {
        val result = dispatch()
        assertEquals(buildJsonObject { put("status", "started"); put("task_id", "t1") }, result)
        assertEquals(listOf(FakePort.Dispatch("Book a meeting room for tomorrow", "Around ten in the morning", "c1")), port.dispatched)
        val entry = DeskTaskEntry("t1", "Book a meeting room", "Book a meeting room for tomorrow", now)
        assertEquals(listOf(entry), ledger.all())
        assertEquals(listOf(entry), notified)
    }

    @Test
    fun dispatchQueuedReportsPosition() {
        port.queueAt = 2
        val result = dispatch()
        assertEquals(buildJsonObject { put("status", "queued"); put("task_id", "t1"); put("position", 2) }, result)
        assertEquals(1, ledger.all().size)
    }

    @Test
    fun dispatchFailureIsNotRecorded() {
        val failing = object : DeskTaskPort by port {
            override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?) = DispatchOutcome.Failed("no_model")
        }
        val result = runBlocking {
            DeskToolExecutor(failing, ledger, words, { now }, "c1", { notified += it })
                .execute(DeskTools.DISPATCH, args("words" to "Check the weather", "title" to "Weather"))
        }
        assertEquals(buildJsonObject { put("status", "failed"); put("reason", "no_model") }, result)
        assertTrue(ledger.all().isEmpty())
        assertTrue(notified.isEmpty())
    }

    @Test
    fun dispatchSameWordsTwiceReturnsExistingTask() {
        dispatch()
        now += DISPATCH_DEDUPE_MS - 1
        val again = dispatch()
        assertEquals(buildJsonObject { put("status", "already_dispatched"); put("task_id", "t1") }, again)
        assertEquals(1, port.dispatched.size)

        now += 2
        val later = dispatch()
        assertEquals("started", later.str("status"))
        assertEquals("t2", later.str("task_id"))
        assertEquals(2, port.dispatched.size)
    }

    @Test
    fun answerAndAddRequireVerifiedWords() {
        dispatch()
        said = { null }
        val rejected = buildJsonObject { put("status", "rejected"); put("reason", "words_not_verified") }
        assertEquals(rejected, run(DeskTools.ANSWER, "task_id" to "t1", "words" to "Pick the second one"))
        assertEquals(rejected, run(DeskTools.ADD, "task_id" to "t1", "words" to "Also order lunch"))
        assertTrue(port.answered.isEmpty())
        assertTrue(port.steered.isEmpty())

        said = { it }
        val ok = buildJsonObject { put("status", "ok") }
        assertEquals(ok, run(DeskTools.ANSWER, "task_id" to "t1", "words" to "Pick the second one"))
        assertEquals(ok, run(DeskTools.ADD, "task_id" to "t1", "words" to "Also order lunch"))
        assertEquals(listOf("t1" to "Pick the second one"), port.answered)
        assertEquals(listOf("t1" to "Also order lunch"), port.steered)
    }

    @Test
    fun portRefusalIsNotAccepted() {
        dispatch()
        port.accept = false
        val refused = buildJsonObject { put("status", "not_accepted") }
        assertEquals(refused, run(DeskTools.ANSWER, "task_id" to "t1", "words" to "OK"))
        assertEquals(refused, run(DeskTools.CANCEL, "task_id" to "t1", "words" to "Do not book it"))
    }

    @Test
    fun cancelGoesToPort() {
        dispatch()
        assertEquals(buildJsonObject { put("status", "ok") }, run(DeskTools.CANCEL, "task_id" to "t1", "words" to "Do not book it"))
        assertEquals(listOf("t1"), port.cancelled)
    }

    @Test
    fun unknownTaskIdIsRejected() {
        dispatch()
        val unknown = buildJsonObject { put("status", "unknown_task") }
        assertEquals(unknown, run(DeskTools.ADD, "task_id" to "t9", "words" to "Also order lunch"))
        assertEquals(unknown, run(DeskTools.ANSWER, "task_id" to "t9", "words" to "OK"))
        assertEquals(unknown, run(DeskTools.CANCEL, "task_id" to "t9"))
        assertEquals(unknown, run(DeskTools.CANCEL))
        assertTrue(port.steered.isEmpty() && port.answered.isEmpty() && port.cancelled.isEmpty())
    }

    @Test
    fun askOwnerIsNotHandledHere() {
        assertEquals(buildJsonObject { put("status", "unsupported") }, run(DeskTools.ASK_OWNER, "question" to "Is that OK"))
        assertEquals(buildJsonObject { put("status", "unsupported") }, run("tap"))
    }

    @Test
    fun toolSetsCarryOnlyHandoffTools() {
        fun names(set: DeskToolSet) = DeskTools.specs(set).map { LlmBrain.toolSpec(it).name }.toSet()
        assertEquals(setOf("dispatch_task", "add_to_task", "answer_task", "cancel_task", "read_task_result"), names(DeskToolSet.User))
        assertEquals(setOf("ask_owner"), names(DeskToolSet.Phone))
        val dispatchSpec = LlmBrain.toolSpec(DeskTools.specs(DeskToolSet.User).first { LlmBrain.toolSpec(it).name == DeskTools.DISPATCH })
        assertFalse(dispatchSpec.description.startsWith("\""))
    }

    
    @Test
    fun dispatchDescriptionNamesWhatTheWorkCanDo() {
        val description = LlmBrain.toolSpec(DeskTools.specs(DeskToolSet.User).first { LlmBrain.toolSpec(it).name == DeskTools.DISPATCH }).description
        for (can in listOf("shell", "curl", "Python", "download", "files", "code", "apps", "web")) assertTrue("missing $can", can in description)
        assertTrue("never means it cannot be done" in description)
    }

    
    @Test
    fun readTaskResultGivesTheWholeResultAndItsDocuments() {
        run(DeskTools.DISPATCH, "words" to "Make a list", "title" to "List")
        val full = (1..400).joinToString("\n") { "Item ${it} \"quotes\" 😀" }
        port.states.getValue("t1").value = TaskState.Succeeded("  $full\n")
        val doc = "| Train | Departs |\n" + (1..2_000).joinToString("\n") { "| G$it | 07:00 |" }
        port.documents["t1"] = listOf(DeskDocument("compare.md", doc), DeskDocument("screenshot.png", null))
        val read = run(DeskTools.READ_RESULT, "task_id" to "t1")
        assertEquals("ok", read.str("status"))
        assertEquals(full, read.str("text"))
        val docs = read["documents"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("compare.md", "screenshot.png"), docs.map { it["name"]!!.jsonPrimitive.content })
        assertEquals(doc, docs[0]["text"]!!.jsonPrimitive.content)
        assertNull(docs[1]["text"])
    }

    @Test
    fun readTaskResultNeedsAKnownFinishedTask() {
        assertEquals("unknown_task", run(DeskTools.READ_RESULT, "task_id" to "t9").str("status"))
        run(DeskTools.DISPATCH, "words" to "Make a list", "title" to "List")
        port.states.getValue("t1").value = TaskState.Running(step = 1, note = "x")
        assertEquals("no_result", run(DeskTools.READ_RESULT, "task_id" to "t1").str("status"))
    }

    
    @Test
    fun resultOfPassesTheFullResultOnWhenDispatchingAndAdding() {
        run(DeskTools.DISPATCH, "words" to "Check the price", "title" to "Price check")
        val full = "P".repeat(20_000) + "End"
        port.states.getValue("t1").value = TaskState.Succeeded(full)

        val second = run(DeskTools.DISPATCH, "words" to "Make a table like this", "title" to "Make table", DeskTools.RESULT_OF to "t1")
        assertEquals("attached", second.str(DeskTools.RESULT_OF))
        val sent = port.dispatched.last().words
        assertTrue(sent.startsWith(com.shlok.ezer.core.engine.agent.talk.QuoteMessage.From.Ezer.header))
        assertTrue(sent.endsWith("\n\nMake a table like this"))
        assertEquals(full, com.shlok.ezer.core.engine.agent.talk.QuoteMessage.parse(sent).quote!!.text)
        assertEquals("Make a table like this", ledger.get("t2")!!.words)
        assertEquals("t1", port.dispatched.last().resultOf)

        port.states.getValue("t2").value = TaskState.Running(step = 1, note = "x")
        val added = run(DeskTools.ADD, "task_id" to "t2", "words" to "Add another column", DeskTools.RESULT_OF to "t1")
        assertEquals("ok", added.str("status"))
        assertEquals(full, com.shlok.ezer.core.engine.agent.talk.QuoteMessage.parse(port.steered.last().second).quote!!.text)
    }

    
    @Test
    fun resultOfFallsBackToTheWordsAlone() {
        val result = run(DeskTools.DISPATCH, "words" to "Make table", "title" to "Make table", DeskTools.RESULT_OF to "t9")
        assertEquals("started", result.str("status"))
        assertEquals("not_found", result.str(DeskTools.RESULT_OF))
        assertEquals("Make table", port.dispatched.last().words)
        assertNull(port.dispatched.last().resultOf)
    }

    @Test
    fun wordsDescriptionIsVerbatimRule() {
        val withWords = DeskTools.specs(DeskToolSet.User).filter { it.getValue("parameters").jsonObject.getValue("properties").jsonObject.containsKey("words") }
        assertEquals(setOf(DeskTools.DISPATCH, DeskTools.ADD, DeskTools.ANSWER, DeskTools.CANCEL), withWords.map { it.str("name") }.toSet())
        withWords.forEach {
            val words = it.getValue("parameters").jsonObject.getValue("properties").jsonObject.getValue("words").jsonObject
            assertEquals("The user's exact words, copied verbatim, not rephrased", words.str("description"))
        }
    }

    @Test
    fun lookupNamesAreUnsupported() {
        val unsupported = buildJsonObject { put("status", "unsupported") }
        assertEquals(unsupported, run("check_tasks"))
        assertEquals(unsupported, run("web_search", "query" to "Tomorrow's weather"))
        assertEquals(unsupported, run("recall_memory", "query" to "Seats"))
        assertTrue(port.dispatched.isEmpty() && port.steered.isEmpty() && port.answered.isEmpty() && port.cancelled.isEmpty())
    }

    @Test
    fun dedupeIgnoresFinishedTask() {
        val finished = listOf(TaskState.Succeeded("Booked"), TaskState.Failed("Full", FailKind.GaveUp), TaskState.Cancelled)
        var latest = dispatch().str("task_id")!!
        finished.forEachIndexed { i, state ->
            port.states.getValue(latest).value = state
            now += 1_000
            val again = dispatch()
            assertEquals("started", again.str("status"))
            assertEquals("t${i + 2}", again.str("task_id"))
            latest = again.str("task_id")!!
        }
        port.states.getValue("t4").value = TaskState.Running(step = 1, note = "tap")
        now += 1_000
        assertEquals(buildJsonObject { put("status", "already_dispatched"); put("task_id", "t4") }, dispatch())
    }

    @Test
    fun dispatchThrowingPortGivesFailed() {
        val throwing = object : DeskTaskPort by port {
            override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?): DispatchOutcome = error("service gone")
        }
        val result = runBlocking {
            DeskToolExecutor(throwing, ledger, words, { now }, "c1", { notified += it })
                .execute(DeskTools.DISPATCH, args("words" to "Check the weather", "title" to "Weather"))
        }
        assertEquals(buildJsonObject { put("status", "failed"); put("reason", "service gone") }, result)
        assertTrue(ledger.all().isEmpty())
        assertTrue(notified.isEmpty())
    }

    @Test
    fun ledgerFindMatchesWordsWithinWindow() {
        ledger.add(DeskTaskEntry("a", "A", "Check the weather", 100))
        ledger.add(DeskTaskEntry("b", "B", "Check the weather", 200))
        assertEquals("b", ledger.find("Check the weather", since = 150)?.taskId)
        assertEquals("b", ledger.find(" Check the weather ", since = 0)?.taskId)
        assertNull(ledger.find("Check the weather", since = 201))
        assertNull(ledger.find("Book a flight", since = 0))
    }
    @Test
    fun dispatchWithFilesChecksWordsAndRecordsTheTask() {
        val result = runBlocking { executor().dispatchWithFiles("Look at this contract", "Read contract") { child -> "Look at this contract\nAttachment: $child/a.pdf" } }
        assertEquals(buildJsonObject { put("status", "started"); put("task_id", "f1") }, result)
        assertEquals(listOf("f1" to "Look at this contract\nAttachment: f1/a.pdf"), port.withFiles)
        val entry = DeskTaskEntry("f1", "Read contract", "Look at this contract", now)
        assertEquals(listOf(entry), ledger.all())
        assertEquals(listOf(entry), notified)
        assertTrue(port.dispatched.isEmpty())

        said = { null }
        val rejected = runBlocking { executor().dispatchWithFiles("Not something the user said", "x") { "Not something the user said" } }
        assertEquals("rejected", rejected.str("status"))
        assertEquals(1, port.withFiles.size)
    }

    @Test
    fun dispatchWithFilesWithoutWordsAndFailedPrepare() {
        said = { null }
        val onlyFiles = runBlocking { executor().dispatchWithFiles("", "a.pdf") { "Attachment: a.pdf" } }
        assertEquals("started", onlyFiles.str("status"))
        assertEquals("a.pdf", ledger.all().single().title)
        val failed = runBlocking { executor().dispatchWithFiles("", "b.pdf") { null } }
        assertEquals(buildJsonObject { put("status", "failed"); put("reason", "files_not_ready") }, failed)
        assertEquals(1, ledger.all().size)
    }

    @Test
    fun dispatchHandsOverTheWholeSentence() {
        val sentence = "Do not delete those photos, first tell me how many there are"
        said = { f -> sentence.takeIf { f in it } }
        assertEquals("started", dispatch("delete those photos").str("status"))
        assertEquals(sentence, port.dispatched.single().words)
        assertEquals(sentence, ledger.all().single().words)
    }

    @Test
    fun addAndAnswerHandOverTheWholeSentence() {
        dispatch()
        val sentence = "Not this one, switch to the one downstairs"
        said = { f -> sentence.takeIf { f in it } }
        run(DeskTools.ADD, "task_id" to "t1", "words" to "switch to the one downstairs")
        run(DeskTools.ANSWER, "task_id" to "t1", "words" to "the one downstairs")
        assertEquals(listOf("t1" to sentence), port.steered)
        assertEquals(listOf("t1" to sentence), port.answered)
    }

    @Test
    fun oneSentenceStartsOneTask() {
        val sentence = "Remember my license plate is 7ABC123, then turn the media volume up two steps"
        said = { f -> sentence.takeIf { DeskWords.matches(it, f) } }
        val first = run(DeskTools.DISPATCH, "words" to "Remember my license plate is 7ABC123", "title" to "Remember license plate", "note" to "Save to memory")
        val second = run(DeskTools.DISPATCH, "words" to "turn the media volume up two steps", "title" to "Raise media volume", "note" to "Up two steps")
        assertEquals("started", first.str("status"))
        assertEquals(buildJsonObject { put("status", "already_dispatched"); put("task_id", "t1") }, second)
        assertEquals(listOf(sentence), port.dispatched.map { it.words })
        assertEquals(1, ledger.all().size)
    }

    @Test
    fun differentSentencesStartTheirOwnTasks() {
        assertEquals("t1", run(DeskTools.DISPATCH, "words" to "Book Japanese food for me", "title" to "Book Japanese food").str("task_id"))
        assertEquals("t2", run(DeskTools.DISPATCH, "words" to "Check the exchange rate", "title" to "Exchange rate").str("task_id"))
        port.states.getValue("t1").value = TaskState.Succeeded("Booked")
        assertEquals("t3", run(DeskTools.DISPATCH, "words" to "Book Japanese food for me", "title" to "Book it again").str("task_id"))
        assertEquals(listOf("Book Japanese food for me", "Check the exchange rate", "Book Japanese food for me"), port.dispatched.map { it.words })
    }

    @Test
    fun cancelNeedsTheCurrentTurnsWords() {
        dispatch()
        val rejected = buildJsonObject { put("status", "rejected"); put("reason", "words_not_verified") }
        assertEquals(rejected, run(DeskTools.CANCEL, "task_id" to "t1"))
        saidNow = { null }
        assertEquals(rejected, run(DeskTools.CANCEL, "task_id" to "t1", "words" to "Do not book it"))
        assertTrue(port.cancelled.isEmpty())
        saidNow = { it }
        assertEquals(buildJsonObject { put("status", "ok") }, run(DeskTools.CANCEL, "task_id" to "t1", "words" to "Do not book it"))
        assertEquals(listOf("t1"), port.cancelled)
    }

    @Test
    fun noWordsAreAcceptedOnAReportTurn() {
        dispatch()
        val none = executor(DeskWords.None)
        val rejected = buildJsonObject { put("status", "rejected"); put("reason", "words_not_verified") }
        runBlocking {
            assertEquals(rejected, none.execute(DeskTools.DISPATCH, args("words" to "Book a meeting room for tomorrow", "title" to "x")))
            assertEquals(rejected, none.execute(DeskTools.ADD, args("task_id" to "t1", "words" to "Also order lunch")))
            assertEquals(rejected, none.execute(DeskTools.ANSWER, args("task_id" to "t1", "words" to "Calculator")))
            assertEquals(rejected, none.execute(DeskTools.CANCEL, args("task_id" to "t1", "words" to "Do not book it")))
            assertEquals(rejected, none.dispatchWithFiles("Look at this contract", "x") { "Look at this contract" })
        }
        assertEquals(1, port.dispatched.size)
        assertTrue(port.steered.isEmpty() && port.answered.isEmpty() && port.cancelled.isEmpty() && port.withFiles.isEmpty())
    }
}
