package com.shlok.ezer.chat

import com.shlok.ezer.contracts.SharedFile
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.settings.ModelChoice
import com.shlok.ezer.core.run.record.RunMetrics
import com.shlok.ezer.core.engine.run.record.RunMetricsStore
import com.shlok.ezer.core.model.usage.ConversationUsage
import com.shlok.ezer.core.model.usage.RequestComposition
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.agent.GeneratedAudio
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ConversationStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun turnTasksRoundTrip() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        val turn = Turn("book a ticket for me", "OK,In progress", "succeeded", atMs = 1, deskTasks = listOf("c1", "c2"))
        store.append("p", turn)
        assertEquals(listOf(turn), ConversationStore(dir).turns("p"))
        File(dir, "old.json").writeText("""[{"userText":"question","outcome":"result","status":"succeeded"}]""")
        assertEquals(emptyList<String>(), ConversationStore(dir).turns("old").single().deskTasks)
        store.append("plain", Turn("question", "result", "succeeded"))
        assertFalse("deskTasks" in File(dir, "plain.json").readText())
    }

    @Test fun appendsWithFilesAtTheSameTimeKeepBothTurns() {
        val dir = tmp.newFolder()
        ConversationStore(dir).append("p", Turn("first", "result", "succeeded", atMs = 1))
        val reads = CountDownLatch(2)
        val store = ConversationStore(dir, readConversation = { file ->
            val text = file.readText()
            // Without the store lock both threads get here with the same old text, and the last write wins.
            reads.countDown()
            reads.await(300, TimeUnit.MILLISECONDS)
            text
        })
        val files = listOf(SharedFile("a.txt", 1, "/workspace/a.txt"))
        val writers = listOf(2L, 3L).map { at ->
            Thread { store.append("p", Turn("turn $at", "result", "succeeded", atMs = at), files) }
        }
        writers.forEach(Thread::start)
        writers.forEach(Thread::join)
        assertEquals(listOf("first", "turn 2", "turn 3"), ConversationStore(dir).turns("p").map { it.userText })
    }

    @Test fun deskChildrenHiddenFromList() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("p", Turn("book a ticket for me", "In progress", "succeeded"))
        store.append("c1", Turn("book a ticket tomorrow morning", "booked", "succeeded"))
        assertNull(store.deskParent("c1"))
        store.setDeskParent("c1", "p")
        assertEquals("p", store.deskParent("c1"))
        assertEquals("p", ConversationStore(dir).deskParent("c1"))
        assertEquals(listOf("p"), ConversationStore(dir).list(includeArchived = true).map { it.id })
        assertNull(store.deskParent("p"))
        store.delete("c1")
        assertFalse(File(dir, "c1.desk_parent").exists())
    }

    @Test fun shownConversationMapsHiddenDeskChildToParent() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("p", Turn("book a ticket for me", "In progress", "desk"))
        store.append("c1", Turn("book a ticket tomorrow morning", "booked", "succeeded"))
        store.setDeskParent("c1", "p")
        assertEquals("p", store.shownConversation("c1"))
        assertEquals("p", store.shownConversation("p"))
        store.setCurrent(CurrentChat.Open("c1"))
        assertEquals(CurrentChat.Open("p"), store.currentChat())
        File(dir, "current").writeText("c1")
        assertEquals(CurrentChat.Open("p"), ConversationStore(dir).currentChat())
        store.delete("p")
        assertEquals("c1", store.shownConversation("c1"))
    }

    @Test fun deskChildShownOnceParentIsGone() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("c1", Turn("book a ticket tomorrow morning", "booked", "succeeded"))
        store.setDeskParent("c1", "p")
        assertEquals(emptyList<String>(), store.list().map { it.id })
        store.append("p", Turn("book a ticket for me", "In progress", "desk"))
        assertEquals(listOf("p"), ConversationStore(dir).list().map { it.id })
        store.delete("p")
        assertEquals(listOf("c1"), store.list().map { it.id })
        assertEquals(listOf("c1"), ConversationStore(dir).list().map { it.id })
        store.append("c2", Turn("check the forecast", "sunny", "succeeded"))
        store.setDeskParent("c2", "never-saved")
        assertTrue("c2" in ConversationStore(dir).list().map { it.id })
    }

    @Test fun deskChildrenListsSavedChildrenOfThatParent() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("p", Turn("book a ticket for me", "In progress", "desk"))
        store.append("c1", Turn("book a ticket tomorrow morning", "booked", "succeeded"))
        store.append("c2", Turn("check train times", "found the info", "succeeded"))
        store.append("x", Turn("other things", "good", "succeeded"))
        store.setDeskParent("c1", "p")
        store.setDeskParent("c2", "p")
        store.setDeskParent("x", "q")
        store.setDeskParent("unsaved", "p")
        assertEquals(setOf("c1", "c2"), store.deskChildren("p").toSet())
        assertEquals(setOf("c1", "c2"), ConversationStore(dir).deskChildren("p").toSet())
        assertEquals(listOf("x"), store.deskChildren("q"))
        assertEquals(emptyList<String>(), store.deskChildren("c1"))
        assertEquals(emptyList<String>(), store.deskChildren(""))
        store.delete("c2")
        assertEquals(listOf("c1"), store.deskChildren("p"))
        store.delete("p")
        assertTrue("c1" in store.list().map { it.id })
    }

    @Test fun failedFileDeletionKeepsHistoryAndAllowsRetry() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("a", Turn("question", "result", "succeeded"))
        store.setCurrent(CurrentChat.Open("a"))
        val blocker = File(dir, "a.json.tmp")
        assertTrue(blocker.mkdir())
        val child = File(blocker, "keep")
        child.writeText("data")

        assertThrows(IOException::class.java) { store.delete("a") }
        assertEquals(CurrentChat.Open("a"), store.currentChat())
        assertEquals(listOf("a"), ConversationStore(dir).list().map { it.id })
        assertTrue(store.rename("a", "kept chat"))
        assertTrue(child.isFile)

        assertTrue(child.delete())
        assertTrue(blocker.delete())
        store.delete("a")
        assertTrue(ConversationStore(dir).list().isEmpty())
        assertNull(store.currentChat())
    }

    @Test fun usageSurvivesHistoryPruningAndNeverChargesAnotherChat() {
        val dir = tmp.newFolder("chats")
        val store = ConversationStore(dir)
        val history = RunMetricsStore(File(dir.parentFile, RunMetricsStore.FILE_NAME), keep = 1)
        store.append("a", Turn("one", "ok", "succeeded", runId = "r1"))
        history.append(RunMetrics(runId = "r1", allInputTokens = 80, allOutputTokens = 4))
        val live = store.meter("a")
        live.record(Usage(100, 10, 40), 1)
        history.append(RunMetrics(runId = "r2"))
        store.append("a", Turn("two", "ok", "succeeded", runId = "r2"))
        live.record(Usage(5, 1), 1)
        val saved = ConversationStore(dir).usageSnapshot("a")
        assertEquals(185L, saved.input)
        assertEquals(15L, saved.output)
        assertTrue(saved.partial)
        assertEquals(0.4, saved.cacheRate!!, 0.00001)
        assertTrue(store.branch("a", "b", 0, origin = BranchOrigin("a", 0, true, 1)))
        assertEquals(ConversationUsage(), store.usageSnapshot("b"))
        val branch = store.meter("b")
        branch.record(Usage(20, 3, cacheReported = true), 1)
        assertEquals(0.0, store.usageSnapshot("b").cacheRate!!, 0.0)
        assertEquals(saved, store.usageSnapshot("a"))
        store.delete("a")
        live.record(Usage(2, 1), 1)
        assertEquals(ConversationUsage(), store.usageSnapshot("a"))
        assertFalse(File(dir, "a.json.usage").exists())
    }

    @Test fun overlappingAuxiliaryCallsAccumulateOnce() {
        val store = ConversationStore(tmp.newFolder())
        val meter = store.meter("chat")
        val jobs = List(4) { Thread { repeat(10) { meter.record(Usage(6, 1), 1) } } }
        jobs.forEach(Thread::start)
        jobs.forEach(Thread::join)
        assertEquals(ConversationUsage(input = 240, output = 40), store.usageSnapshot("chat"))
    }

    @Test fun persistsAcrossInstances() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        a.append(id, Turn("check the forecast", "sunny", "succeeded"))
        a.append(id, Turn("book tickets", "verification code\n\"cannot get past\"", "failed"))
        val b = ConversationStore(dir)
        assertEquals(listOf(Turn("check the forecast", "sunny", "succeeded"), Turn("book tickets", "verification code\n\"cannot get past\"", "failed")), b.turns(id).map { it.copy(atMs = null) })
        assertEquals(emptyList<Turn>(), b.turns(b.newConversation()))
        assertNotEquals(id, b.newConversation())
    }

    @Test fun appendStampsNewTurnsAndPreservesExplicitTimes() {
        val dir = tmp.newFolder("times")
        var now = 1_000L
        val store = ConversationStore(dir, clock = { now })
        store.append("c", Turn("one", "A", "succeeded"))
        now = 2_000L
        store.append("c", Turn("two", "B", "succeeded", atMs = 42L))
        now = 3_000L
        store.append("c", Turn("three", "C", "succeeded"))
        assertEquals(listOf(42L, 1_000L, 3_000L), ConversationStore(dir).turns("c").map { it.atMs })
        val saved = Json.parseToJsonElement(java.io.File(dir, "c.json").readText()) as JsonArray
        assertEquals(listOf("42", "1000", "3000"), saved.map { (it as JsonObject).getValue("atMs").toString() })
    }

    
    @Test fun lateTurnGoesBackToWhenItWasSaid() {
        val dir = tmp.newFolder("late")
        val store = ConversationStore(dir, clock = { 0L })
        store.append("c", Turn("can you hear me", "can hear", "desk", atMs = 887L))
        store.append("c", Turn("", "Shenzhen is cloudy today", "desk_report", atMs = 946L))
        store.append("c", Turn("look at the Shenzhen weather", "checking", "desk", atMs = 898L))
        store.append("c", Turn("", "arrived later at the same moment", "desk_report", atMs = 946L))
        assertEquals(
            listOf("can hear", "checking", "Shenzhen is cloudy today", "arrived later at the same moment"),
            ConversationStore(dir).turns("c").map { it.outcome },
        )
    }

    @Test fun oldTurnKeepsUnknownTimeWhenANewTurnIsAppended() {
        val dir = tmp.newFolder("old")
        java.io.File(dir, "c.json").writeText("""[{"userText":"old","outcome":"good","status":"succeeded"}]""")
        val store = ConversationStore(dir, clock = { 99L })
        assertNull(store.turns("c").single().atMs)
        store.append("c", Turn("new", "fine too", "succeeded"))
        val read = ConversationStore(dir).turns("c")
        assertEquals(listOf(null, 99L), read.map { it.atMs })
        val saved = Json.parseToJsonElement(java.io.File(dir, "c.json").readText()) as JsonArray
        assertFalse("atMs" in (saved[0] as JsonObject))
        assertEquals("99", (saved[1] as JsonObject).getValue("atMs").toString())
    }

    @Serializable
    private data class LegacyTurn(val userText: String, val outcome: String, val status: String)

    @Test fun oldReaderIgnoresTheNewOptionalTimeField() {
        val dir = tmp.newFolder("compat")
        ConversationStore(dir).append("c", Turn("question", "the answer", "succeeded", atMs = 123L))
        val raw = java.io.File(dir, "c.json").readText()
        val old = Json { ignoreUnknownKeys = true }.decodeFromString<List<LegacyTurn>>(raw)
        assertEquals(listOf(LegacyTurn("question", "the answer", "succeeded")), old)
    }

    
    @Test fun persistsKeptPage() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        a.append(id, Turn("play the course,keep it running", "playback started", "succeeded", runId = "r1", keptPage = "course.example.com"))
        a.append(id, Turn("thank you", "you are welcome", "succeeded", runId = "r2"))
        assertEquals(listOf("course.example.com", null), ConversationStore(dir).turns(id).map { it.keptPage })
        a.updateTurn(id, "r1") { it.copy(keptPageClosed = "expired") }
        assertEquals("expired", ConversationStore(dir).turns(id).first().keptPageClosed)
        assertFalse("keptPage" in java.io.File(dir, "$id.json").readText().substringAfter("thank you"))
    }

    
    @Test fun persistsUsedGroups() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        a.append(id, Turn("open settings", "ready", "succeeded", groups = listOf("phone", "web")))
        a.append(id, Turn("thank you", "you are welcome", "succeeded"))
        assertEquals(listOf(listOf("phone", "web"), emptyList()), ConversationStore(dir).turns(id).map { it.groups })
        assertFalse("groups" in java.io.File(dir, "$id.json").readText().substringAfter("thank you"))
    }

    
    @Test fun persistsInterruptedReplies() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        a.append(id, Turn("check the forecast", "cloudy tomorrow", "succeeded", steers = listOf("change it to check tomorrow", "also check the day after tomorrow"), interruptedReplies = listOf("sunny today", "")))
        a.append(id, Turn("thank you", "you are welcome", "succeeded", steers = listOf("good")))
        val read = ConversationStore(dir).turns(id)
        assertEquals(listOf(listOf("sunny today", ""), emptyList()), read.map { it.interruptedReplies })
        assertEquals(listOf("change it to check tomorrow", "also check the day after tomorrow"), read.first().steers)
        assertFalse("interruptedReplies" in java.io.File(dir, "$id.json").readText().substringAfter("thank you"))
    }

    
    @Test fun persistsOutcomeSystemType() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        a.append(id, Turn("do research", "cancelled", "cancelled", runId = "r1", outcomeSystemType = "task_cancelled"))
        a.append(id, Turn("thank you", "cancelled", "succeeded", runId = "r2"))
        assertEquals(listOf("task_cancelled", null), ConversationStore(dir).turns(id).map { it.outcomeSystemType })
        assertFalse("outcomeSystemType" in java.io.File(dir, "$id.json").readText().substringAfter("thank you"))
        a.updateTurn(id, "r1") { it.copy(outcome = "found two posts", outcomeSystemType = null) }
        assertEquals(null, ConversationStore(dir).turns(id).first().outcomeSystemType)
    }

    
    @Test fun persistsFinishedReplies() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        a.append(id, Turn("check the forecast", "cloudy tomorrow", "succeeded", steers = listOf("change it to check tomorrow"), finishedReplies = listOf("sunny today,highest 25 degrees.")))
        a.append(id, Turn("thank you", "you are welcome", "succeeded", steers = listOf("good")))
        assertEquals(listOf(listOf("sunny today,highest 25 degrees."), emptyList()), ConversationStore(dir).turns(id).map { it.finishedReplies })
        assertFalse("finishedReplies" in java.io.File(dir, "$id.json").readText().substringAfter("thank you"))
    }

    
    @Test fun deleteRemovesTheConversationAndItsSidecars() = kotlinx.coroutines.runBlocking {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        val other = store.newConversation()
        store.append(id, Turn("check the forecast", "sunny", "succeeded"))
        store.setTitle(id, "weather")
        store.setPinned(id, true, at = 5L)
        store.setProject(id, "proj-sidecar")
        java.io.File(dir, "$id.json.corrupt-1").writeText("x")
        java.io.File(dir, "$id.json.tmp").writeText("x")
        store.append(other, Turn("book tickets", "ready", "succeeded"))
        val changes = mutableListOf<String>()
        val deletions = mutableListOf<String>()
        val job = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { store.changes.collect { changes += it } }
        val gone = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { store.deletions.collect { deletions += it } }
        store.delete(id)
        kotlinx.coroutines.yield()
        job.cancel()
        gone.cancel()
        assertEquals(listOf(id), changes)
        assertEquals(listOf(id), deletions)
        assertEquals(setOf("$id.epoch", "$other.json"), dir.list()!!.toSet())
        assertEquals(listOf(other), store.list().map { it.id })
        assertEquals(emptyList<Turn>(), store.turns(id))
        assertEquals(null, store.title(id))
        assertEquals(null, store.pinnedAt(id))
    }

    
    @Test fun deleteRemovesAHalfWrittenBranchOrigin() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        val other = store.newConversation()
        store.append(id, Turn("check the forecast", "sunny", "succeeded"))
        java.io.File(dir, "$id.branch.tmp").writeText("x")
        store.append(other, Turn("book tickets", "ready", "succeeded"))
        store.delete(id)
        assertEquals(setOf("$id.epoch", "$other.json"), dir.list()!!.toSet())
    }

    
    @Test fun renameByUserWinsOverAutoTitle() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        store.append(id, Turn("check the weather in Shanghai tomorrow", "sunny", "succeeded"))
        assertTrue(store.rename(id, "  weather  "))
        assertFalse(store.setTitle(id, "Shanghai weather"))
        assertEquals("weather", ConversationStore(dir).title(id))

        val other = store.newConversation()
        store.append(other, Turn("book tickets", "ready", "succeeded"))
        assertTrue(store.setTitle(other, "book train tickets"))
        assertTrue(store.rename(other, "ticket home"))
        assertFalse(store.rename(other, "   "))
        assertEquals("ticket home", store.title(other))
        assertEquals(setOf("weather", "ticket home"), store.list().map { it.title }.toSet())

        store.delete(other)
        assertFalse(store.rename(other, "edit again"))
    }

    
    @Test fun pinPersistsAndShowsInTheList() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        store.append("a", Turn("one", "good", "succeeded"))
        store.append("b", Turn("two", "good", "succeeded"))
        assertTrue(store.setPinned("a", true, at = 123L))
        val again = ConversationStore(dir)
        assertEquals(123L, again.pinnedAt("a"))
        assertEquals(null, again.pinnedAt("b"))
        assertEquals(mapOf("a" to 123L, "b" to null), again.list().associate { it.id to it.pinnedAt })
        assertTrue(again.setPinned("a", false))
        assertEquals(null, again.pinnedAt("a"))
        assertFalse(java.io.File(dir, "a.pin").exists())
        again.delete("b")
        assertFalse(again.setPinned("b", true))
    }

    
    @Test fun lateWritesDoNotReviveADeletedConversation() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        store.append(id, Turn("check the forecast", "sunny", "succeeded", runId = "r1"))
        store.delete(id)
        assertFalse(store.setTitle(id, "weather"))
        store.updateTurn(id, "r1") { it.copy(outcome = "backfilled") }
        assertEquals(listOf("$id.epoch"), dir.list()!!.toList())
        assertEquals(emptyList<Turn>(), store.turns(id))

        store.append(id, Turn("come again", "good", "succeeded"))
        assertTrue(store.setTitle(id, "come again"))
        assertEquals(listOf("come again"), store.list().map { it.title })
    }

    
    @Test fun staleRunWriteDoesNotReviveADeletedConversation() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        val runEpoch = store.epoch(id)
        store.append(id, Turn("check the forecast", "sunny", "succeeded"))
        store.setProject(id, "proj-sidecar")

        store.delete(id)
        assertEquals(runEpoch + 1, store.epoch(id))

        store.append(id, Turn("check the forecast", "stopped", "cancelled", runId = "r1"), runEpoch = runEpoch)

        assertEquals(emptyList<Turn>(), store.turns(id))
        assertTrue(store.list(includeArchived = true).isEmpty())
        assertNull(store.projectId(id))
        assertFalse(java.io.File(dir, "$id.json").exists())
        assertFalse(store.setTitle(id, "weather"))
        assertFalse(java.io.File(dir, "$id.title").exists())
    }

    
    @Test fun writeWithTheCurrentEpochStartsAFreshConversationAfterDelete() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        val staleEpoch = store.epoch(id)
        store.append(id, Turn("check the weather daily", "sunny yesterday", "succeeded"))
        store.delete(id)

        val freshEpoch = store.epoch(id)
        store.append(id, Turn("check the weather daily", "sunny yesterday", "succeeded", runId = "run-old"), runEpoch = staleEpoch)
        assertTrue(store.turns(id).isEmpty())

        store.append(id, Turn("check the weather daily", "sunny today", "succeeded", runId = "run-new"), runEpoch = freshEpoch)
        assertEquals(listOf("sunny today"), store.turns(id).map { it.outcome })
        assertEquals(listOf(id), store.list().map { it.id })

        store.append(id, Turn("check the weather daily", "backfilled by an old run", "cancelled", runId = "run-old"), runEpoch = staleEpoch)
        assertEquals(listOf("sunny today"), store.turns(id).map { it.outcome })
    }

    
    @Test fun staleEpochIsRejectedByANewStoreInstance() {
        val dir = tmp.newFolder("c")
        val first = ConversationStore(dir)
        val id = first.newConversation()
        val runEpoch = first.epoch(id)
        first.append(id, Turn("check the forecast", "sunny", "succeeded"))
        first.delete(id)

        val reopened = ConversationStore(dir)
        assertEquals(runEpoch + 1, reopened.epoch(id))
        reopened.append(id, Turn("check the forecast", "backfilled", "succeeded"), runEpoch = runEpoch)

        assertTrue(reopened.turns(id).isEmpty())
        assertTrue(reopened.list().isEmpty())
        assertFalse(java.io.File(dir, "$id.json").exists())
    }

    
    @Test fun failedDeleteKeepsHistoryAndTheEpochStaysMonotonic() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        store.append(id, Turn("check the forecast", "sunny", "succeeded"))
        val runEpoch = store.epoch(id)
        val blocker = java.io.File(dir, "$id.json.tmp")
        assertTrue(blocker.mkdir())
        val child = java.io.File(blocker, "keep")
        child.writeText("data")

        assertThrows(IOException::class.java) { store.delete(id) }
        assertEquals(listOf(id), store.list().map { it.id })
        assertTrue(store.epoch(id) > runEpoch)
        store.append(id, Turn("old run", "backfilled", "succeeded"), runEpoch = runEpoch)
        assertEquals(listOf("check the forecast"), store.turns(id).map { it.userText })

        child.delete()
        assertTrue(blocker.delete())
        store.delete(id)
        assertFalse(java.io.File(dir, "$id.json").exists())
    }

    @Test fun corruptFileReadsAsEmpty() {
        val dir = tmp.newFolder("c")
        val s = ConversationStore(dir)
        java.io.File(dir, "x.json").writeText("{not json")
        assertEquals(emptyList<Turn>(), s.turns("x"))
        s.append("x", Turn("a", "b", "cancelled"))
        assertEquals(1, s.turns("x").size)
    }

    @Test fun corruptFileIsMovedAsideNotOverwritten() {
        val dir = tmp.newFolder("c")
        val s = ConversationStore(dir)
        java.io.File(dir, "x.json").writeText("{not json")
        s.append("x", Turn("a", "b", "cancelled"))
        val aside = dir.listFiles().orEmpty().filter { it.name.startsWith("x.json.corrupt-") }
        assertEquals(1, aside.size)
        assertEquals("{not json", aside.single().readText())
        assertEquals(listOf(Turn("a", "b", "cancelled")), s.turns("x").map { it.copy(atMs = null) })
        assertEquals(listOf("x"), s.list().map { it.id })
    }

    @Test fun listsConversationsNewestFirst() {
        val dir = tmp.newFolder("c")
        val s = ConversationStore(dir)
        val a = s.newConversation()
        val b = s.newConversation()
        s.append(a, Turn("check the forecast", "sunny", "succeeded"))
        s.append(b, Turn("book tickets", "ready", "succeeded"))
        s.append(b, Turn("change the ticket", "ready", "succeeded"))
        java.io.File(dir, "$a.json").setLastModified(1_000)
        java.io.File(dir, "$b.json").setLastModified(2_000)
        java.io.File(dir, "broken.json").writeText("{")
        assertEquals(listOf(b to "book tickets", a to "check the forecast"), s.list().map { it.id to it.title })
    }

    @Test fun unverifiedTurnKeepsItsNote() {
        val dir = tmp.newFolder()
        val id = ConversationStore(dir).let { s -> s.newConversation().also { s.append(it, Turn("check the balance", "balance 10 yuan", "unverified", note = "screenshot protection")) } }
        assertEquals(listOf(Turn("check the balance", "balance 10 yuan", "unverified", note = "screenshot protection")), ConversationStore(dir).turns(id).map { it.copy(atMs = null) })
    }

    @Test fun turnKeepsItsRunId() {
        val dir = tmp.newFolder()
        val s = ConversationStore(dir)
        val id = s.newConversation()
        s.append(id, Turn("check the forecast", "sunny", "succeeded", runId = "20261023-120000-abc123"))
        s.append(id, Turn("old one", "good", "succeeded"))
        assertEquals(listOf("20261023-120000-abc123", null), ConversationStore(dir).turns(id).map { it.runId })
    }

    @Test fun memoryNotesStoredWithoutContentAndStripped() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        val note = com.shlok.ezer.core.engine.memory.MemoryNote(com.shlok.ezer.core.engine.memory.NoteKind.added, "m1", "t1", null)
        val other = com.shlok.ezer.core.engine.memory.MemoryNote(com.shlok.ezer.core.engine.memory.NoteKind.pending, "m2", "t2", "m2")
        store.append("c1", Turn("order takeout", "ok", "succeeded", runId = "r1"))
        store.updateTurn("c1", "r1") { it.copy(memoryNotes = listOf(note, other), usedMemory = listOf("m1", "m3")) }
        val raw = java.io.File(dir, "c1.json").readText()
        assertTrue(raw.contains("\"memoryId\":\"m1\""))
        assertFalse(raw.contains("text"))
        assertEquals(listOf(note, other), ConversationStore(dir).turns("c1").single().memoryNotes)
        store.stripMemory(setOf("m1"))
        val t = ConversationStore(dir).turns("c1").single()
        assertEquals(listOf(other), t.memoryNotes)
        assertEquals(listOf("m3"), t.usedMemory)
        store.stripMemory(null)
        assertTrue(ConversationStore(dir).turns("c1").single().memoryNotes.isEmpty())
    }

    @Test fun filesKeptPerTurn() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        val f = SharedFile("image.png", 1234, "Download/Ezer/image.png", "content://media/external/downloads/7")
        a.append(id, Turn("draw", "ready", "succeeded"), listOf(f))
        a.append(id, Turn("come again", "good", "succeeded"))
        val b = ConversationStore(dir)
        assertEquals(listOf(listOf(f), emptyList()), b.records(id).map { it.second })
        assertEquals(2, b.turns(id).size)
    }

    @Test fun filesSurviveNoteUpdatesAndStrip() {
        val dir = tmp.newFolder("d")
        val store = ConversationStore(dir)
        val f = SharedFile("table.csv", 10, "Download/Ezer/table.csv", "content://media/external/downloads/8")
        store.append("c1", Turn("export", "ready", "succeeded", runId = "r1"), listOf(f))
        val note = com.shlok.ezer.core.engine.memory.MemoryNote(com.shlok.ezer.core.engine.memory.NoteKind.added, "m1", "t1", null)
        store.updateTurn("c1", "r1") { it.copy(memoryNotes = listOf(note)) }
        store.stripMemory(null)
        val r = ConversationStore(dir).records("c1").single()
        assertEquals(listOf(f), r.second)
        assertTrue(r.first.memoryNotes.isEmpty())
    }

    @Test fun announcesChangedConversations() = kotlinx.coroutines.test.runTest {
        val s = ConversationStore(tmp.newFolder("c"))
        val seen = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { s.changes.collect { seen += it } }
        backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { s.deletions.collect { deleted += it } }
        s.append("a", Turn("check the forecast", "sunny", "succeeded", runId = "r1", usedMemory = listOf("m1")))
        s.append("b", Turn("book tickets", "ready", "succeeded"))
        s.updateTurn("a", "r1") { it.copy(outcome = "sunny turning cloudy") }
        s.updateTurn("a", "missing") { it }
        s.stripMemory(setOf("m1"))
        assertEquals(listOf("a", "b", "a", "a"), seen)
        assertEquals(emptyList<String>(), deleted)
    }

    
    @Test fun pageOriginPersistsAndIsOptional() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val plain = a.newConversation()
        a.append(plain, Turn("check the forecast", "sunny", "succeeded"))
        val paged = a.newConversation()
        assertTrue(a.setPageOrigin(paged, PageOrigin("https://shop.example.com/s?k=1", "shop.example.com", "search")))
        a.append(paged, Turn("pick one", "good", "succeeded"))
        val b = ConversationStore(dir)
        assertEquals(PageOrigin("https://shop.example.com/s?k=1", "shop.example.com", "search"), b.pageOrigin(paged))
        assertEquals(null, b.pageOrigin(plain))
        val listed = b.list().associateBy { it.id }
        assertEquals("shop.example.com", listed.getValue(paged).page?.host)
        assertEquals(null, listed.getValue(plain).page)
        assertFalse(java.io.File(dir, "$paged.json").readText().contains("shop.example.com"))
        java.io.File(dir, "$plain.page").writeText("{not json")
        assertEquals(null, b.pageOrigin(plain))
        b.delete(paged)
        assertFalse(java.io.File(dir, "$paged.page").exists())
        assertFalse(b.setPageOrigin(paged, PageOrigin("https://a.example/", "a.example")))
    }

    
    @Test fun remembersTheConversationOnScreen() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        a.append(id, Turn("check the forecast", "sunny", "succeeded"))
        assertEquals(null, a.currentChat())

        a.setCurrent(CurrentChat.Fresh)
        assertEquals(CurrentChat.Fresh, a.currentChat())
        assertEquals(CurrentChat.Fresh, ConversationStore(dir).currentChat())
        assertEquals(listOf(id), ConversationStore(dir).list().map { it.id })

        a.setCurrent(CurrentChat.Open(id))
        assertEquals(CurrentChat.Open(id), ConversationStore(dir).currentChat())
        assertEquals(CurrentChat.Open(id), ConversationStore(dir).current.value)
        assertEquals(setOf("$id.json", "current"), dir.list()!!.toSet())
        assertEquals(listOf(id), a.list().map { it.id })

        a.delete(id)
        assertEquals(null, ConversationStore(dir).currentChat())
    }

    
    @Test fun branchCopiesThroughTheChosenTurn() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("one", "A", "succeeded", atMs = 11L))
        store.append(source, Turn("two", "B", "succeeded", atMs = 22L))
        store.append(source, Turn("three", "C", "succeeded", atMs = 33L))
        val target = store.newConversation()
        assertTrue(store.branch(source, target, throughTurn = 1))
        assertEquals(
            listOf(Turn("one", "A", "succeeded", atMs = 11L), Turn("two", "B", "succeeded", atMs = 22L)),
            ConversationStore(dir).turns(target),
        )
        assertEquals(listOf("one", "two", "three"), store.turns(source).map { it.userText })
    }

    
    @Test fun branchCopiesTitlePageAndOriginButNotPin() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("check the forecast", "sunny", "succeeded"))
        store.setTitle(source, "original chat")
        store.setPinned(source, true, at = 1L)
        val page = PageOrigin("https://a.example/", "a.example", "example")
        store.setPageOrigin(source, page)
        val target = store.newConversation()
        val origin = BranchOrigin(source, 0, afterTurn = true, at = 123L)
        assertTrue(store.branch(source, target, 0, title = "original chat · branch", origin = origin))
        val again = ConversationStore(dir)
        assertEquals("original chat · branch", again.title(target))
        assertEquals(page, again.pageOrigin(target))
        assertEquals(origin, again.branchOrigin(target))
        assertEquals(null, again.pinnedAt(target))
    }

    
    @Test fun branchRejectsBadInput() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("one", "A", "succeeded"))
        store.append(source, Turn("two", "B", "succeeded"))
        val target = store.newConversation()

        assertFalse(store.branch("missing", target, 0))
        assertFalse(java.io.File(dir, "$target.json").exists())

        java.io.File(dir, "broken.json").writeText("{not json")
        assertFalse(store.branch("broken", target, 0))

        assertFalse(store.branch(source, target, throughTurn = 2))
        assertFalse(store.branch(source, target, throughTurn = -1))
        assertFalse(java.io.File(dir, "$target.json").exists())
        assertFalse(java.io.File(dir, "$target.branch").exists())

        store.append(target, Turn("existing", "good", "succeeded"))
        assertFalse(store.branch(source, target, 0))
        assertEquals(listOf("existing"), store.turns(target).map { it.userText })
    }

    
    @Test fun branchOfBranchWorks() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("one", "A", "succeeded"))
        store.append(source, Turn("two", "B", "succeeded"))
        store.append(source, Turn("three", "C", "succeeded"))
        val middle = store.newConversation()
        assertTrue(store.branch(source, middle, 2, origin = BranchOrigin(source, 2, afterTurn = true, at = 1L)))
        val leaf = store.newConversation()
        assertTrue(store.branch(middle, leaf, 0, origin = BranchOrigin(middle, 0, afterTurn = true, at = 2L)))
        assertEquals(listOf("one"), store.turns(leaf).map { it.userText })
        assertEquals(middle, store.branchOrigin(leaf)?.parentId)
        assertEquals(source, store.branchOrigin(middle)?.parentId)
    }

    
    @Test fun deleteRemovesBranchSidecar() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("one", "A", "succeeded"))
        val target = store.newConversation()
        assertTrue(store.branch(source, target, 0, origin = BranchOrigin(source, 0, afterTurn = true, at = 1L)))
        val origin = java.io.File(dir, "$target.branch")
        assertTrue(origin.isFile)
        store.delete(target)
        assertFalse(origin.exists())
        assertEquals(null, store.branchOrigin(target))
    }

    
    @Test fun listExposesBranchOrigin() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("one", "A", "succeeded"))
        val target = store.newConversation()
        val origin = BranchOrigin(source, 0, afterTurn = true, at = 9L)
        assertTrue(store.branch(source, target, 0, origin = origin))
        val listed = ConversationStore(dir).list().associateBy { it.id }
        assertEquals(origin, listed.getValue(target).branchOf)
        assertEquals(null, listed.getValue(source).branchOf)
    }

    
    @Test fun branchBeforeCopiesOnlyEarlierTurns() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("one", "A", "succeeded"))
        store.append(source, Turn("two", "B", "succeeded"))
        store.append(source, Turn("three", "C", "succeeded"))
        val page = PageOrigin("https://a.example/", "a.example", "example")
        store.setPageOrigin(source, page)
        val target = store.newConversation()
        val origin = BranchOrigin(source, 1, afterTurn = false, at = 2L)

        assertTrue(store.branchBefore(source, target, beforeTurn = 1, title = "original chat · branch", origin = origin))

        assertEquals(listOf("one"), ConversationStore(dir).turns(target).map { it.userText })
        assertEquals(origin, store.branchOrigin(target))
        assertEquals(page, store.pageOrigin(target))
        assertEquals(listOf("one", "two", "three"), store.turns(source).map { it.userText })
    }

    
    @Test fun branchBeforeTheFirstTurnMakesAnEmptyBranch() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("one", "A", "succeeded"))
        val target = store.newConversation()
        val origin = BranchOrigin(source, 0, afterTurn = false, at = 3L)

        assertTrue(store.branchBefore(source, target, beforeTurn = 0, title = "one · branch", origin = origin))

        assertEquals(emptyList<Turn>(), store.turns(target))
        assertTrue(java.io.File(dir, "$target.json").isFile)
        assertTrue(store.list().none { it.id == target })
        assertEquals("one · branch", store.title(target))
        assertEquals(origin, store.branchOrigin(target))
        store.append(target, Turn("ask another way", "another answer", "succeeded"))
        assertEquals(listOf("ask another way"), store.turns(target).map { it.userText })
        assertTrue(store.list().any { it.id == target })
    }

    
    
    @Test fun personaBindingRoundTripsAndRecordsSwitches() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        assertNull(store.persona(id))
        assertTrue(store.setPersona(id, "p1", at = 10L))
        assertEquals("p1", ConversationStore(dir).persona(id)?.personaId)
        assertEquals(emptyList<PersonaSwitch>(), store.persona(id)?.history)
        assertTrue(store.setPersona(id, "p2", at = 20L))
        assertEquals(listOf(PersonaSwitch(20L, "p1", "p2")), store.persona(id)?.history)
        assertTrue(store.setPersona(id, "p2", at = 30L))
        assertEquals(1, store.persona(id)?.history?.size)
        assertTrue(store.setPersona(id, null))
        assertNull(store.persona(id))
        assertFalse(java.io.File(dir, "$id.persona").exists())
    }

    
    @Test fun personaBindingFollowsBranchesAndDeletion() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("one", "A", "succeeded"))
        store.append(source, Turn("two", "B", "succeeded"))
        store.setPersona(source, "p1", at = 10L)
        store.setPersona(source, "p2", at = 20L)
        val target = store.newConversation()
        assertTrue(store.branch(source, target, throughTurn = 0))
        assertEquals("p2", store.persona(target)?.personaId)
        assertEquals(emptyList<PersonaSwitch>(), store.persona(target)?.history)
        store.delete(source)
        assertFalse(java.io.File(dir, "$source.persona").exists())
    }

    
    @Test fun personaBindingRejectsBadIds() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        assertFalse(store.setPersona(id, "../escape"))
        assertNull(store.persona(id))
        java.io.File(dir, "$id.persona").writeText("""{"current":"../escape"}""")
        assertNull(store.persona(id))
    }

    
    @Test fun archivedConversationsHiddenUntilRequested() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        store.append("a", Turn("check the forecast", "sunny", "succeeded"))
        store.append("b", Turn("book tickets", "ready", "succeeded"))

        assertTrue(store.setArchived("a", true, at = 123L))
        assertEquals(123L, store.archivedAt("a"))
        assertEquals(listOf("b"), store.list().map { it.id })
        assertEquals(setOf("a", "b"), store.list(includeArchived = true).map { it.id }.toSet())
        assertEquals(123L, store.list(includeArchived = true).first { it.id == "a" }.archivedAt)

        val reopened = ConversationStore(dir)
        assertEquals(123L, reopened.archivedAt("a"))
        assertEquals(listOf("b"), reopened.list().map { it.id })

        assertTrue(reopened.setArchived("a", false))
        assertNull(reopened.archivedAt("a"))
        assertEquals(setOf("a", "b"), reopened.list().map { it.id }.toSet())
    }

    
    @Test fun unarchiveRecordsTheRestoreTime() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        store.append("a", Turn("check the forecast", "sunny", "succeeded"))
        store.setArchived("a", true, at = 1L)

        assertTrue(store.setArchived("a", false, at = 456L))
        assertEquals(456L, store.restoredAt("a"))
        assertEquals(456L, ConversationStore(dir).list(includeArchived = true).single().restoredAt)

        store.delete("a")
        assertFalse(File(dir, "a.restored").exists())
        assertNull(ConversationStore(dir).restoredAt("a"))
    }

    
    @Test fun deleteRemovesArchiveSidecar() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        store.append("a", Turn("check the forecast", "sunny", "succeeded"))
        store.setArchived("a", true, at = 1L)
        assertTrue(File(dir, "a.archive").isFile)

        store.delete("a")

        assertFalse(File(dir, "a.archive").exists())
        assertNull(ConversationStore(dir).archivedAt("a"))
        assertTrue(ConversationStore(dir).list(includeArchived = true).isEmpty())
    }

    
    @Test fun branchDoesNotInheritArchive() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("one", "A", "succeeded"))
        store.setArchived(source, true, at = 1L)
        val target = store.newConversation()

        assertTrue(store.branch(source, target, 0))

        assertNull(store.archivedAt(target))
        assertTrue(store.list().any { it.id == target })
        assertTrue(store.list().none { it.id == source })
    }

    
    @Test fun corruptArchiveFileIsTreatedAsActive() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        store.append("a", Turn("check the forecast", "sunny", "succeeded"))
        File(dir, "a.archive").writeText("not-a-time")

        assertNull(store.archivedAt("a"))
        assertEquals(listOf("a"), store.list().map { it.id })
    }

    
    @Test fun appendClearsArchiveButEditingAnExistingTurnDoesNot() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        store.append("a", Turn("check the forecast", "sunny", "succeeded"))
        store.setArchived("a", true, at = 1L)

        store.updateTurn("a", runId = "missing") { it }
        store.setTitle("a", "weather")
        assertEquals(1L, store.archivedAt("a"))

        store.append("a", Turn("and tomorrow", "also sunny", "succeeded"))

        assertNull(store.archivedAt("a"))
        assertTrue(store.list().any { it.id == "a" })
    }

    @Test fun generatedAudiosSurviveReopen() {
        val dir = tmp.newFolder("audio")
        val store = ConversationStore(dir)
        val audios = listOf(
            GeneratedAudio("/workspace/out/audio/line.wav", 1_200L, "hello", 42L),
            GeneratedAudio("/workspace/out/audio/two.mp3", null, null, null),
        )
        store.append("a", Turn("say something", "good", "succeeded", audios = audios))
        assertEquals(audios, ConversationStore(dir).turns("a").single().audios)
    }

    @Test fun projectSidecarPersistsInheritsOnBranchAndCleansOnDelete() {
        val dir = tmp.newFolder("project-sidecar")
        val store = ConversationStore(dir)
        val a = store.newConversation()
        store.append(a, Turn("first turn", "ready", "succeeded"))
        assertTrue(store.setProject(a, "proj-1"))
        assertFalse(store.setProject(a, "../bad"))
        assertEquals("proj-1", ConversationStore(dir).projectId(a))
        assertEquals("proj-1", store.list().single { it.id == a }.projectId)

        val branched = store.newConversation()
        assertTrue(store.branch(a, branched, 0))
        assertEquals("proj-1", ConversationStore(dir).projectId(branched))

        store.delete(a)
        assertNull(store.projectId(a))
        assertFalse(File(dir, "$a.project").exists())
        assertFalse(store.setProject(a, "proj-2"))
        assertEquals("proj-1", store.projectId(branched))

        assertTrue(store.setProject(branched, null))
        assertNull(store.projectId(branched))
        assertFalse(File(dir, "$branched.project").exists())
    }

    @Test fun callRecordsRoundTrip() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        val turn = Turn("what is the time", "nine o'clock", "desk", atMs = 300, callId = "a")
        store.append("p", turn)
        assertEquals("a", ConversationStore(dir).turns("p").single().callId)
        store.append("plain", Turn("question", "result", "succeeded"))
        assertFalse("callId" in File(dir, "plain.json").readText())

        store.recordCall("p", ConversationCall("b", 500))
        store.recordCall("p", ConversationCall("a", 200))
        store.recordCall("p", ConversationCall("a", 200, 400, ConversationCall.END_IDLE, spoke = true))
        val calls = ConversationStore(dir).calls("p")
        assertEquals(listOf("a", "b"), calls.map { it.id })
        assertEquals(400L, calls.first().endMs)
        assertEquals(ConversationCall.END_IDLE, calls.first().endReason)
        assertEquals(emptyList<ConversationCall>(), store.calls("plain"))

        store.delete("p")
        assertEquals(emptyList<ConversationCall>(), ConversationStore(dir).calls("p"))
        assertFalse(dir.listFiles().orEmpty().any { it.name.endsWith(".calls") })
    }

    @Test fun generatedVideosSurviveReopen() {
        val dir = tmp.newFolder("video")
        val store = ConversationStore(dir)
        val videos = listOf(
            com.shlok.ezer.core.agent.GeneratedVideo("/workspace/out/video/take.mp4", 5_000L, 1280, 720, "sunset by the sea", 42L),
            com.shlok.ezer.core.agent.GeneratedVideo("/workspace/out/video/raw.mp4"),
        )
        store.append("a", Turn("generate a clip", "good", "succeeded", videos = videos))
        assertEquals(videos, ConversationStore(dir).turns("a").single().videos)
    }

    @Test fun miniAppMarksSurviveReopen() {
        val dir = tmp.newFolder("miniapp")
        val store = ConversationStore(dir)
        val marks = listOf(
            com.shlok.ezer.core.miniapp.MiniAppMark("ledger-3f9a", "track spending"),
            com.shlok.ezer.core.miniapp.MiniAppMark("ledger-3f9a", "track spending", batch = 7L),
        )
        store.append("a", Turn("log a lunch 18", "all noted", "succeeded", miniapps = marks))
        assertEquals(marks, ConversationStore(dir).turns("a").single().miniapps)
        store.append("b", Turn("hello", "hello", "succeeded"))
        assertEquals(emptyList<com.shlok.ezer.core.miniapp.MiniAppMark>(), ConversationStore(dir).turns("b").single().miniapps)
    }

    @Test fun deskChildUsageForwardsToActiveParentAndStopsAfterParentDelete() = runBlocking {
        val dir = tmp.newFolder("desk-usage")
        val store = ConversationStore(dir)
        store.setDeskParent("c1", "p")
        val firstUpdate = CompletableDeferred<ConversationUsage>()
        val observer = launch(start = CoroutineStart.UNDISPATCHED) {
            store.observeUsage("p").collect { usage ->
                if (usage.input > 0 && !firstUpdate.isCompleted) firstUpdate.complete(usage)
            }
        }
        val comp = RequestComposition("gpt-main", 2, 128_000, 100, 50, 20, 30, 10)
        val childMeter = store.meter("c1")
        childMeter.request(comp)
        childMeter.record(Usage(120, 18, 80, cacheReported = true), 1)
        val expected1 = ConversationUsage(input = 120, output = 18, cached = 80, cacheReportedInput = 120, latest = comp)
        assertEquals(expected1, store.usageSnapshot("c1"))
        assertEquals(expected1, store.usageSnapshot("p"))
        assertEquals(expected1, withTimeout(5_000) { firstUpdate.await() })
        observer.cancel()

        store.append("p", Turn("look up for me", "good", "desk"))
        val reopened = ConversationStore(dir)
        reopened.meter("c1").record(Usage(30, 5, 10, cacheReported = true), 1)
        val expected2 = ConversationUsage(input = 150, output = 23, cached = 90, cacheReportedInput = 150, latest = comp)
        assertEquals(expected2, reopened.usageSnapshot("p"))
        assertEquals(expected2, reopened.observeUsage("p").first())
        assertTrue(reopened.branch("p", "b", 0, origin = BranchOrigin("p", 0, true, 1)))
        assertEquals(ConversationUsage(), reopened.usageSnapshot("b"))

        reopened.delete("p")
        assertFalse(File(dir, "p.json.usage").exists())
        reopened.meter("c1").record(Usage(40, 6), 1)
        assertEquals(ConversationUsage(input = 190, output = 29, cached = 90, cacheReportedInput = 150, latest = comp), reopened.usageSnapshot("c1"))
        assertEquals(ConversationUsage(), reopened.usageSnapshot("p"))
        assertFalse(File(dir, "p.json.usage").exists())

        ConversationStore(dir).meter("c1").record(Usage(10, 2), 1)
        assertFalse(File(dir, "p.json.usage").exists())
    }

    @Test fun deskChildRunsOnTheParentsMainChoice() {
        val store = ConversationStore(tmp.newFolder())
        store.setDeskParent("c1", "p")
        assertNull(store.runMainChoice("c1"))
        store.setSettings("p", ConversationSettings(ModelChoice.Group("group-1")))
        assertEquals(ModelChoice.Group("group-1"), store.runMainChoice("c1"))
        store.setSettings("p", ConversationSettings(ModelChoice.Model("cfg-x")))
        assertEquals(ModelChoice.Model("cfg-x"), store.runMainChoice("c1"))
        assertEquals(ConversationSettings(), store.settings("c1"))
    }

    @Test fun deskChildPrefersTheParentsUnsavedChoice() {
        val store = ConversationStore(tmp.newFolder())
        store.setDeskParent("c1", "p")
        store.setSettings("p", ConversationSettings(ModelChoice.Model("cfg-old")))
        store.setPendingMainChoice("p", ModelChoice.Model("cfg-x"))
        assertEquals(ModelChoice.Model("cfg-x"), store.runMainChoice("c1"))
        store.setPendingMainChoice("p", null)
        assertNull(store.runMainChoice("c1"))
    }

    @Test fun ownMainChoiceWinsAndPlainChatsIgnoreOthers() {
        val store = ConversationStore(tmp.newFolder())
        store.setDeskParent("c1", "p")
        store.setSettings("p", ConversationSettings(ModelChoice.Model("cfg-x")))
        store.setSettings("c1", ConversationSettings(ModelChoice.Model("cfg-own")))
        assertEquals(ModelChoice.Model("cfg-own"), store.runMainChoice("c1"))
        assertNull(store.runMainChoice("plain"))
    }

    @Test fun editTurnUserTextUpdatesOnlyTargetTurnAndPreservesFilesAndLaterTurns() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        val f0 = SharedFile("a.txt", 10, "Download/Ezer/a.txt", "content://a")
        store.append("c1", Turn("first prompt", "first reply", "succeeded", runId = "r0"), listOf(f0))
        store.append("c1", Turn("second prompt", "second reply", "succeeded", runId = "r1"))

        assertFalse(store.editTurnUserText("c1", 0, "   "))
        assertFalse(store.editTurnUserText("c1", 2, "nope"))
        assertFalse(store.editTurnUserText("missing", 0, "nope"))
        assertTrue(store.editTurnUserText("c1", 0, "edited first prompt"))
        assertTrue(store.editTurnUserText("c1", 0, "edited first prompt v2"))

        val records = ConversationStore(dir).records("c1")
        assertEquals(2, records.size)
        assertEquals("edited first prompt v2", records[0].first.userText)
        assertTrue(records[0].first.edited)
        assertEquals(listOf("first prompt", "edited first prompt"), records[0].first.editHistory)
        assertEquals("first reply", records[0].first.outcome)
        assertEquals("r0", records[0].first.runId)
        assertEquals(listOf(f0), records[0].second)
        assertEquals("second prompt", records[1].first.userText)
        assertFalse(records[1].first.edited)
        assertEquals("second reply", records[1].first.outcome)
    }

    @Test fun truncateFromDropsTargetAndLaterTurns() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("c1", Turn("t0", "a0", "succeeded"))
        store.append("c1", Turn("t1", "a1", "succeeded"))
        store.append("c1", Turn("t2", "a2", "succeeded"))

        assertFalse(store.truncateFrom("c1", -1))
        assertFalse(store.truncateFrom("c1", 3))
        assertFalse(store.truncateFrom("missing", 0))

        assertTrue(store.truncateFrom("c1", 1))
        assertEquals(listOf("t0"), ConversationStore(dir).turns("c1").map { it.userText })

        assertTrue(store.truncateFrom("c1", 0))
        assertTrue(ConversationStore(dir).turns("c1").isEmpty())
    }

    @Test fun resentTurnKeepsEditHistoryButIsNoLongerMarkedEdited() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("c1", Turn("v1", "a1", "succeeded"))
        assertTrue(store.truncateFrom("c1", 0))
        store.carryEditHistory("c1", "v2", listOf("v1"))
        store.append("c1", Turn("v2", "a2", "succeeded"))

        val stored = ConversationStore(dir).turns("c1").single()
        assertEquals("v2", stored.userText)
        assertFalse(stored.edited)
        assertEquals(listOf("v1"), stored.editHistory)
    }

    @Test fun listReadsSummaryTableAndWritesUpdateItInPlace() {
        val dir = tmp.newFolder()
        var reads = 0
        val s = ConversationStore(dir, readConversation = { reads++; it.readText() })
        s.append("a", Turn("check the forecast", "sunny", "succeeded"))
        s.append("b", Turn("book tickets", "ready", "succeeded"))
        s.setDeskParent("child", "a")
        s.append("child", Turn("subtask", "good", "succeeded"))
        listOf("a", "b", "child").forEachIndexed { i, id -> java.io.File(dir, "$id.json").setLastModified(1_000L * (i + 1)) }
        assertEquals(setOf("a", "b"), s.list().map { it.id }.toSet())
        val loaded = reads

        s.rename("a", "weather")
        s.setPinned("b", true, at = 5)
        s.setArchived("b", true, at = 6)
        s.setProject("a", "p1")
        s.setSettings("a", ConversationSettings(ModelChoice.Model("cfg")))
        s.append("c", Turn("new chat", "good", "succeeded"))
        val listed = s.list(includeArchived = true).associateBy { it.id }
        assertEquals(loaded, reads)
        assertEquals("weather", listed.getValue("a").title)
        assertEquals("p1", listed.getValue("a").projectId)
        assertEquals(5L, listed.getValue("b").pinnedAt)
        assertEquals(6L, listed.getValue("b").archivedAt)
        assertEquals("c", s.list().first().id)
        assertFalse(s.list().any { it.id == "b" })
        assertEquals(listOf("child"), s.deskChildren("a"))
        assertEquals(setOf("cfg"), s.referencedModelConfigIds())

        s.delete("a")
        assertEquals(setOf("b", "c", "child"), s.list(includeArchived = true).map { it.id }.toSet())
        assertTrue(s.referencedModelConfigIds().isEmpty())
        assertEquals(s.list(includeArchived = true), ConversationStore(dir).list(includeArchived = true))
    }
}
