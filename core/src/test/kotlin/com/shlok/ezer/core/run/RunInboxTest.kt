package com.shlok.ezer.core.run

import com.shlok.ezer.core.engine.run.RunInbox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class RunInboxTest {
    @Test fun withdrawingOneMessageLeavesTheOthersInOrder() {
        val inbox = RunInbox()
        inbox.steer("a", "Change this line")
        inbox.steer("b", "Keep this line")
        assertTrue(inbox.withdrawSteer("a"))
        assertFalse(inbox.withdrawSteer("a"))
        assertEquals(listOf(RunInbox.UserSteer("b", "Keep this line")), inbox.takeSteers())
    }

    @Test fun withdrawingTheLastMessageClearsTheWakeup() {
        val inbox = RunInbox()
        inbox.steer("a", "Withdraw")
        assertTrue(inbox.withdrawSteer("a"))
        assertFalse(inbox.hasSteers())
        assertTrue(inbox.redirects.tryReceive().isFailure)
        assertTrue(inbox.close().isEmpty())
    }

    @Test fun consumedOrClosedMessagesCannotBeWithdrawn() {
        val consumed = RunInbox()
        consumed.steer("a", "Already handed to the model")
        assertEquals(1, consumed.takeSteers().size)
        assertFalse(consumed.withdrawSteer("a"))
        val closed = RunInbox()
        closed.steer("b", "Left for the next task")
        closed.close()
        assertFalse(closed.withdrawSteer("b"))
        assertEquals(listOf(RunInbox.UserSteer("b", "Left for the next task")), closed.handoffUnconsumed())
    }

    @Test fun remoteSteersCannotBeWithdrawn() {
        val inbox = RunInbox()
        inbox.steerCurrent("r", "Added from the computer")
        inbox.steer("p", "Interjected from the phone")
        assertFalse(inbox.withdrawSteer("r"))
        assertTrue(inbox.withdrawSteer("p"))
        assertTrue(inbox.hasSteers())
        assertEquals(listOf(RunInbox.UserSteer("r", "Added from the computer", currentTaskOnly = true)), inbox.takeSteers())
    }

    @Test fun withdrawalAndModelPickupHaveOnlyOneWinner() {
        repeat(100) {
            val inbox = RunInbox()
            inbox.steer("a", "Original words")
            val withdrawn = AtomicBoolean()
            val editor = Thread { withdrawn.set(inbox.withdrawSteer("a")) }
            editor.start()
            val pickedUp = inbox.takeSteers()
            editor.join()
            assertEquals(1, (if (withdrawn.get()) 1 else 0) + pickedUp.size)
        }
    }

    
    @Test fun answersDropPageValueMarks() = kotlinx.coroutines.test.runTest {
        val inbox = RunInbox()
        var got: String? = null
        inbox.bind(object : RunInbox.Handler {
            override suspend fun answer(text: String, askId: String?): Boolean { got = text; return true }
            override suspend fun confirm(choice: com.shlok.ezer.core.action.ConfirmChoice, askId: String?) = false
            override suspend fun handBack(result: com.shlok.ezer.core.tool.HandBack, askId: String?) = false
            override fun cancel() {}
        })
        assertEquals(InputReceipt.Accepted, inbox.send(RunInput.Answer("Want " + com.shlok.ezer.core.miniapp.PageValues.mark("two boxes"))))
        assertEquals("Want two boxes", got)
    }
}
