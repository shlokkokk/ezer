package com.shlok.ezer.task

import com.shlok.ezer.core.agent.GateReason
import com.shlok.ezer.core.agent.RunProgress
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.progress.TaskStage
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.strings.EnglishStrings
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class TaskChipLabelTest {
    @get:Rule val texts = EnglishStrings()
    private val running = TaskState.Running(3, "private note", reason = "private reason")
    private val stage = TaskStage(1, 3, "buy", "Rail · buy tickets")
    private fun label(state: TaskState) = taskChip(RunOrigin.Ui, state, stage)

    @Test fun onlyActiveUserStartedTasksRequestAChip() {
        for (origin in RunOrigin.entries - RunOrigin.Ui) assertNull(taskChip(origin, running))
        for (state in listOf(TaskState.Idle, TaskState.Held(GateReason.queued("next")), TaskState.Cancelled, TaskState.Succeeded("done"))) {
            assertNull(label(state))
        }
    }

    @Test fun currentStageSurvivesToolsThinkingAndUnrelatedQuantities() {
        for (tool in listOf(null, "phone_observe", "phone_tap", "web_navigate")) {
            assertEquals("1/3 buy", label(running.copy(tool = tool, progress = RunProgress.Batch(20))))
        }
        assertEquals("1/3 buy", label(running.copy(progress = RunProgress.Task("private", 5, 8, null))))
        assertEquals("1/3 · Rail · buy tickets", chipDetail(running, stage))
        assertEquals("Preparing", taskChip(RunOrigin.Ui, running.copy(step = 0)))
        assertEquals("Running", taskChip(RunOrigin.Ui, running))
        assertEquals("Thinking", chipDetail(running))
    }

    @Test fun aTaskOfOneStageIsNotCounted() {
        val only = TaskStage(1, 1, "buy", "Rail · buy tickets")
        assertEquals("buy", taskChip(RunOrigin.Ui, running, only))
        assertEquals("Running", taskChip(RunOrigin.Ui, running, only.copy(label = "")))
        assertEquals("Rail · buy tickets", chipDetail(running, only))
    }

    @Test fun personalDetailsNeverBecomeWaitingLabels() {
        val request = ConfirmationRequest(IrrevAction.order, "private recipient", "private content", null, "app")
        assertEquals("Waiting for your OK", label(TaskState.WaitingConfirmation(request)))
        assertEquals("Waiting for your answer", label(TaskState.WaitingInput("private question")))
        assertEquals("Take over", label(TaskState.WaitingTakeover("payment", "private", amount = "999")))
        assertEquals("Waiting for unlock", label(TaskState.Held(TaskGate.LOCKED)))
    }
}
