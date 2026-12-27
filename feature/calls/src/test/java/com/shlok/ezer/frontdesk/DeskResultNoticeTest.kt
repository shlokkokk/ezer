package com.shlok.ezer.frontdesk

import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.frontdesk.DeskTools
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.strings.EnglishStrings
import com.shlok.ezer.chat.DeskReports
import com.shlok.ezer.task.ownResultNotice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DeskResultNoticeTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val texts = EnglishStrings()

    private class FakeRun(override val conversationId: String, override val key: String, initial: TaskState) : DeskRun {
        val flow = MutableStateFlow(initial)
        override val state: StateFlow<TaskState> get() = flow
        override fun steer(words: String) = true
        override fun answer(words: String) {}
        override fun cancel() {}
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun tearDown() = scope.cancel()

    private inner class Rig {
        val store = ConversationStore(tmp.newFolder())
        val runs = MutableStateFlow<List<DeskRun>>(emptyList())
        val notices = mutableListOf<DeskNotice>()
        val port = AppDeskTaskPort(store, runs, { runs.value }, { _, _, _ -> }, { 1 }, scope, { "not started" }, { "interrupted" })
        val registry = DeskRegistry(store, port, DeskNotifier(store) { synchronized(notices) { notices += it } }, { null })

        
        suspend fun dispatch(words: String): String =
            registry.executor("p", AnyWords).execute(DeskTools.DISPATCH, buildJsonObject { put("words", words) })["task_id"]!!.jsonPrimitive.content

        
        fun taskNotices(run: FakeRun, end: TaskState, restored: Boolean = false): Int {
            val delivery = Delivery.Result("result:${run.key}", run.conversationId, "ready", restored = restored)
            return if (ownResultNotice(delivery, run.key, end, registry::reportsEnding)) 1 else 0
        }

        fun deskNotices() = synchronized(notices) { notices.size }
    }

    private suspend fun eventually(what: String, check: () -> Boolean) {
        try {
            withTimeout(5_000) { while (!check()) delay(10) }
        } catch (e: Exception) {
            throw AssertionError("timed out waiting for $what", e)
        }
    }

    @Test fun aDeskFollowedRunNotifiesExactlyOnce() = runBlocking {
        val rig = Rig()
        val child = rig.dispatch("check the forecast")
        val run = FakeRun(child, "k1", TaskState.Running(1, "open weather"))
        rig.runs.value = listOf(run)
        eventually("port binds the run") { rig.port.followedTaskOf("k1") == child }

        val end = TaskState.Succeeded("sunny")
        run.flow.value = end
        val own = rig.taskNotices(run, end)
        eventually("desk report") { rig.deskNotices() == 1 }
        assertEquals(0, own)
        assertEquals(1, rig.deskNotices() + own)
    }

    @Test fun aRunTypedInTheChildNotifiesItself() = runBlocking {
        val rig = Rig()
        val child = rig.dispatch("check the forecast")
        val first = FakeRun(child, "k1", TaskState.Running(1, "open weather"))
        rig.runs.value = listOf(first)
        eventually("port binds the run") { rig.port.followedTaskOf("k1") == child }
        first.flow.value = TaskState.Succeeded("sunny")
        eventually("desk report") { rig.deskNotices() == 1 }
        rig.runs.value = emptyList()

        val second = FakeRun(child, "k2", TaskState.Running(1, "then check tomorrow"))
        rig.runs.value = listOf(second)
        val end = TaskState.Succeeded("cloudy tomorrow")
        second.flow.value = end
        delay(200)
        assertEquals(1, rig.taskNotices(second, end))
        assertEquals("desk stays quiet about a run it does not follow", 1, rig.deskNotices())
    }

    @Test fun aRecoveredResendNotifiesItself() = runBlocking {
        val rig = Rig()
        val child = rig.dispatch("check the forecast")
        val run = FakeRun(child, "k1", TaskState.Running(1, "open weather"))
        rig.runs.value = listOf(run)
        eventually("port binds the run") { rig.port.followedTaskOf("k1") == child }
        assertEquals(1, rig.taskNotices(run, TaskState.Succeeded("sunny"), restored = true))
        assertTrue(ownResultNotice(Delivery.Result("result:k1", child, "sunny", restored = true), null, TaskState.Idle) { _, _ -> true })
    }

    @Test fun noLiveDeskOrACancelMeansTheTaskNotifies() = runBlocking {
        val rig = Rig()
        val child = rig.dispatch("check the forecast")
        val run = FakeRun(child, "k1", TaskState.Running(1, "open weather"))
        rig.runs.value = listOf(run)
        eventually("port binds the run") { rig.port.followedTaskOf("k1") == child }
        assertTrue(rig.registry.reportsEnding("k1", TaskState.Succeeded("sunny")))
        assertFalse(rig.registry.reportsEnding("k1", TaskState.Cancelled))
        assertFalse(rig.registry.reportsEnding("k1", TaskState.Running(2, "still doing it")))
        rig.registry.forget("p")
        assertFalse(rig.registry.reportsEnding("k1", TaskState.Succeeded("sunny")))
    }

    @Test fun aDeskFollowedQuestionWritesNoLineAndNoSecondNotification() = runBlocking {
        val rig = Rig()
        val child = rig.dispatch("book tickets")
        val run = FakeRun(child, "k1", TaskState.Running(1, "open ticketing"))
        rig.runs.value = listOf(run)
        eventually("port binds the run") { rig.port.followedTaskOf("k1") == child }
        run.flow.value = TaskState.WaitingInput("what time train?")
        eventually("the desk sees the question") {
            rig.registry.desk("p").active.value.any { it.taskId == child && it.need?.prompt == "what time train?" }
        }
        assertTrue(rig.store.turns("p").none { it.status == DeskReports.STATUS })
        assertEquals(0, rig.deskNotices())
    }
}
