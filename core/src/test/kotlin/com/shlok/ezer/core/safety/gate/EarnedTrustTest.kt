package com.shlok.ezer.core.safety.gate

import com.shlok.ezer.core.action.ConfirmChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EarnedTrustTest {
    @get:Rule val folder = TemporaryFolder()
    private val day = 24 * 60 * 60_000L
    private var now = 1_000 * day
    private val file by lazy { folder.root.resolve("approval/trust.json") }
    private val trust by lazy { EarnedTrust(file) { now } }

    private fun message(to: String = "Nora", app: String = "com.chat", action: IrrevAction = IrrevAction.send, amount: String? = null) =
        ConfirmationRequest(action, to, "Hello", amount, app)

    private fun yes(times: Int, req: ConfirmationRequest = message()) = repeat(times) { TaskTrust(trust, "chat").answered(req, true) }

    @Test fun itIsOfferedAfterThreeTasksAndCountsOnlyAfterAYes() {
        yes(2)
        assertNull(trust.offer("chat"))
        yes(1)
        assertFalse("An offer alone changes nothing", trust.covers(message()))
        assertNull("Only where the task ran", trust.offer("other"))
        trust.accept(trust.offer("chat")!!)
        assertTrue(trust.covers(message()))
        assertNull(trust.offer("chat"))
    }

    @Test fun manyMessagesOfOneTaskCountOnce() {
        val task = TaskTrust(trust, "chat")
        repeat(5) { task.answered(message(), true) }
        assertNull(trust.offer("chat"))
    }

    @Test fun itIsForOnePersonInOneApp() {
        yes(3); trust.accept(trust.offer("chat")!!)
        for (other in listOf(message("Nora Smith"), message("Nora -"), message("nora"), message(app = "com.other"), message(action = IrrevAction.delete),
            message(action = IrrevAction.submit), message(amount = "5"), message(to = " "))) assertFalse("$other", trust.covers(other))
    }

    @Test fun moneyDeletionsAndPostsAreNeverOffered() {
        for (r in listOf(message(action = IrrevAction.order), message(action = IrrevAction.pay), message(action = IrrevAction.delete), message(action = IrrevAction.submit), message(amount = "5"))) yes(5, r)
        assertNull(trust.offer("chat"))
    }

    @Test fun aNoStartsFromTheBeginningAndEndsIt() {
        yes(2); TaskTrust(trust, "chat").answered(message(), false); yes(2)
        assertNull(trust.offer("chat"))
        yes(1); trust.accept(trust.offer("chat")!!)
        TaskTrust(trust, "chat").answered(message(), false)
        assertFalse(trust.covers(message()))
    }

    @Test fun aCardThatNobodyAnsweredSaysNothingAboutThePerson() {
        yes(3); trust.accept(trust.offer("chat")!!)
        fun gate() = ConfirmationGate(TaskTrust(trust, "chat")).apply { declare(message(), message().app, taskWide = true, alone = true) }
        val away = gate()
        away.decide(ConfirmChoice.Deny, 1, answered = false)
        assertTrue(trust.covers(message()))
        assertEquals("Still refused in this task", DeclareResult.Declined, away.declare(message(), message().app, taskWide = true, alone = true))
        gate().decide(ConfirmChoice.Deny, 1)
        assertFalse(trust.covers(message()))
    }

    @Test fun itEndsByItselfAndAClockSetBackDoesNotStretchIt() {
        yes(3); trust.accept(trust.offer("chat")!!)
        now += 89 * day; assertTrue(trust.covers(message()))
        now += 2 * day; assertFalse(trust.covers(message()))
        now -= 200 * day; assertFalse(trust.covers(message()))
    }

    @Test fun whoWantsToKeepBeingAskedIsNotBothered() {
        yes(3); trust.refuse(trust.offer("chat")!!); yes(5)
        assertNull(trust.offer("chat"))
        now += 91 * day; yes(3)
        assertNotNull(trust.offer("chat"))
    }

    @Test fun oldYesesAreForgotten() {
        yes(2); now += 61 * day; yes(1)
        assertNull(trust.offer("chat"))
    }

    @Test fun aBrokenFileMeansAsking() {
        yes(3); trust.accept(trust.offer("chat")!!)
        file.writeText("{")
        assertFalse(trust.covers(message()))
        assertEquals(emptyList<EarnedTrust.Entry>(), trust.trusted())
    }
}
