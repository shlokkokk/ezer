package com.shlok.ezer.task

import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EvalHooksTest {
    private val hooks = EvalHooks()

    @After fun reset() { hooks.reset() }

    @Test fun autoAnswerUsedWhenSet() {
        var asked: Pair<String, List<String>?>? = null
        hooks.autoAnswer = { prompt, options -> asked = prompt to options; "pick the first" }
        assertEquals("pick the first", hooks.answerFor(TaskState.WaitingInput("which one?", listOf("A", "B"))))
        assertEquals("which one?" to listOf("A", "B"), asked)
        assertNull(hooks.answerFor(TaskState.Running(3, "")))
    }

    @Test fun noHookMeansWaitForUser() {
        assertNull(hooks.answerFor(TaskState.WaitingInput("which one?")))
        hooks.autoAnswer = { _, _ -> null }
        assertNull(hooks.answerFor(TaskState.WaitingInput("which one?")))
        hooks.autoAnswer = { _, _ -> "  " }
        assertNull(hooks.answerFor(TaskState.WaitingInput("which one?")))
    }

    @Test fun autoDecideOnlyForConfirmation() {
        val r = ConfirmationRequest(IrrevAction.delete, "notes", "remove", null, "com.notes")
        assertNull(hooks.decisionFor(TaskState.WaitingConfirmation(r)))
        var seen: ConfirmationRequest? = null
        hooks.autoDecideConfirmation = { seen = it; false }
        assertEquals(false, hooks.decisionFor(TaskState.WaitingConfirmation(r)))
        assertEquals(r, seen)
        assertNull(hooks.decisionFor(TaskState.WaitingInput("?")))
        hooks.reset()
        assertNull(hooks.autoDecideConfirmation)
    }
}
