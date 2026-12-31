package com.shlok.ezer.chat.ui

import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.strings.EnglishStrings
import com.shlok.ezer.takeover.Takeover
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What was said later always stands lower, and what a schedule only checks is no part of the chat. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatOrderTest {
    @get:Rule val texts = EnglishStrings()
    @get:Rule val tmp = TemporaryFolder()

    private object NoActions : TaskActions {
        override fun start(goal: String, conversationId: String) {}
        override fun steer(conversationId: String, messageId: String, text: String) {}
        override fun enqueueFollowUp(conversationId: String, messageId: String, text: String, startIfIdle: Boolean) = true
        override fun cancelIn(conversationId: String) {}
        override fun resumeIn(conversationId: String) {}
        override fun takeOverIn(conversationId: String) {}
        override fun handBackIn(conversationId: String) {}
        override fun finishedMyselfIn(conversationId: String) {}
        override fun skipIn(conversationId: String) {}
        override fun answerIn(conversationId: String, text: String) {}
        override fun approveIn(conversationId: String, key: Int) {}
        override fun declineIn(conversationId: String, key: Int) {}
    }

    private val store by lazy { ConversationStore(tmp.root) }
    private val shown = MutableStateFlow<Pair<String, TaskState>?>(null)
    private val active = MutableStateFlow(emptyList<String>())
    private var goal = "It rains tomorrow"
    private var checks = true

    private fun TestScope.open(): ChatViewModel {
        store.append(ID, Turn("first", "one", "succeeded", runId = "r1"))
        val vm = ChatViewModel(backgroundScope, MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None), NoActions, store,
            shownTask = shown, activeConversations = active, runGoal = { goal }, runChecks = { checks }, io = StandardTestDispatcher(testScheduler), sandboxReady = MutableStateFlow(true))
        vm.openConversation(ID)
        runCurrent()
        return vm
    }

    private fun TestScope.run(vararg states: TaskState) {
        active.value = listOf(ID)
        states.forEach { shown.value = ID to it; runCurrent() }
        active.value = emptyList()
        runCurrent()
    }

    private fun TestScope.saved(vm: ChatViewModel, vararg turns: Turn) {
        turns.forEach { store.append(ID, it) }
        vm.refresh()
        runCurrent()
    }

    private val ChatViewModel.goals get() = ui.value.exchanges.map { it.goal }

    @Test
    fun aCheckIsShownWhileItRunsAndLeavesNothing() = runTest {
        val vm = open()
        active.value = listOf(ID)
        shown.value = ID to TaskState.Running(1, "")
        runCurrent()
        assertEquals(listOf("first", goal), vm.goals)
        shown.value = ID to TaskState.Succeeded("{\"met\": false, \"value\": \"rain=false\"}")
        runCurrent()
        assertEquals(listOf("first"), vm.goals)
        assertEquals(ComposerMode.Idle, vm.ui.value.composer)
        assertFalse(vm.ui.value.pip.visible)
    }

    @Test
    fun whatIsSaidAfterACheckStandsAtTheEnd() = runTest {
        val vm = open()
        run(TaskState.Running(1, ""), TaskState.Succeeded("{\"met\": false}"))
        saved(vm, Turn("second", "two", "succeeded", runId = "r2"), Turn("third", "three", "succeeded", runId = "r3"))
        assertEquals(listOf("first", "second", "third"), vm.goals)
    }

    @Test
    fun aFailedCheckIsShownOnceFromWhatWasSaved() = runTest {
        val vm = open()
        run(TaskState.Running(1, ""), TaskState.Failed("no web", FailKind.Environment))
        saved(vm, Turn(goal, "check did not finish", "failed", runId = "r2"), Turn("third", "three", "succeeded", runId = "r3"))
        assertEquals(listOf("first", goal, "third"), vm.goals)
    }

    @Test
    fun aTurnThatWasNeverSavedKeepsItsPlace() = runTest {
        checks = false
        goal = "not saved"
        val vm = open()
        run(TaskState.Running(1, ""), TaskState.Succeeded("done"))
        assertEquals(listOf("first", "not saved"), vm.goals)
        saved(vm, Turn("second", "two", "succeeded", runId = "r2"))
        saved(vm, Turn("third", "three", "succeeded", runId = "r3"))
        assertEquals(listOf("first", "not saved", "second", "third"), vm.goals)
    }

    @Test
    fun theAnswerOfACheckIsNotShownWhileItIsWritten() = runTest {
        val vm = open()
        active.value = listOf(ID)
        shown.value = ID to TaskState.Running(1, "", preview = "{\"met\": fa")
        runCurrent()
        assertNull(vm.ui.value.exchanges.last().draft)
    }

    private companion object { const val ID = "c1" }
}
