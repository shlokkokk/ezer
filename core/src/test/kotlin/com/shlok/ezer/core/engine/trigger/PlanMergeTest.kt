package com.shlok.ezer.core.engine.trigger

import com.shlok.ezer.core.trigger.ConditionNotify
import com.shlok.ezer.core.trigger.ExecutionWindow
import com.shlok.ezer.core.trigger.PlanDraft
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerSnapshot
import com.shlok.ezer.core.trigger.TriggerWindow
import com.shlok.ezer.core.trigger.TriggerWindowState.ActionDispatched
import com.shlok.ezer.core.trigger.TriggerWindowState.Dispatched
import com.shlok.ezer.core.trigger.TriggerWindowState.Failed
import com.shlok.ezer.core.trigger.TriggerWindowState.Skipped
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The editor is open, and meanwhile something happens to the plan. */
class PlanMergeTest {
    private val now = ms("2026-06-08T09:00:00Z")
    private val once = TriggerDefinition("p", "chat", "goal", now + 60_000)
    private val hourly = once.copy(intervalMs = 3_600_000)
    private val nine = daily(listOf("09:00"), "UTC", now + 86_400_000)

    /** [meanwhile] happens while the editor shows [plan]; then the editor saves what [change] makes of it at [at]. */
    private fun saved(plan: TriggerDefinition, at: Long = now, meanwhile: PlanBook.() -> Unit = {}, change: PlanDraft.() -> PlanDraft): PlanBook {
        val book = PlanBook(TriggerSnapshot(listOf(plan), emptyList()))
        book.meanwhile()
        assertTrue(book.edit(editedTrigger(plan.toPlanDraft().change(), plan, "", "", at), plan))
        return book
    }
    private val PlanBook.plan get() = get("p")!!
    private fun PlanBook.change(step: (TriggerDefinition) -> TriggerDefinition) = upsert(step(plan))
    private val newText: PlanDraft.() -> PlanDraft = { copy(content = "another") }

    @Test fun aOneTimePlanThatRanMeanwhileStaysOver() {
        val book = saved(once, meanwhile = { mark(claimDue(now + 60_000).single().key, Failed) }, change = newText)
        assertEquals(once.copy(goal = "another", enabled = false), book.plan)
    }

    @Test fun aOneTimePlanThatRanMeanwhileRunsAtItsNewTime() {
        val book = saved(once, meanwhile = { mark(claimDue(now + 60_000).single().key, Failed) }) { copy(firstAt = "2026-06-08T10:00:00Z") }
        assertTrue(book.plan.enabled); assertEquals(now + 3_600_000, book.plan.nextAtMs)
    }

    @Test fun aPauseMeanwhileStaysAlsoWithANewTime() {
        val pause: PlanBook.() -> Unit = { change { it.copy(enabled = false) } }
        listOf(once, hourly, nine).forEach { assertFalse(saved(it, meanwhile = pause, change = newText).plan.enabled) }
        assertFalse(saved(once, meanwhile = pause) { copy(firstAt = "2026-06-08T10:00:00Z") }.plan.enabled)
        assertTrue("turned on meanwhile", saved(nine.copy(enabled = false), meanwhile = { change { it.copy(enabled = true) } }, change = newText).plan.enabled)
        assertFalse("the editor turns it off", saved(nine, meanwhile = { change { it.copy(nextAtMs = now + 5) } }) { copy(enabled = false) }.plan.enabled)
    }

    @Test fun aMoveMeanwhileStaysUnlessTheEditorGivesATime() {
        for (plan in listOf(once, hourly, nine)) {
            val moved: PlanBook.() -> Unit = { change { it.rescheduledTo(now + 7_200_000, windows()) } }
            assertEquals(now + 7_200_000, saved(plan, meanwhile = moved, change = newText).plan.nextAtMs)
        }
        assertEquals(listOf("20:00"), saved(nine, meanwhile = { change { it.rescheduledTo(now + 7_200_000, windows()) } }) { copy(clock = "20:00") }.plan.clocks)
        assertEquals(now + 1_800_000, saved(once, meanwhile = { change { it.copy(nextAtMs = now + 9) } }) { copy(firstAt = "2026-06-08T09:30:00Z") }.plan.nextAtMs)
    }

    @Test fun anotherRuleMeanwhileStays() {
        assertEquals(1_800_000L, saved(hourly, meanwhile = { change { it.copy(intervalMs = 1_800_000) } }, change = newText).plan.intervalMs)
        assertEquals(listOf("07:00"), saved(once, meanwhile = { change { it.copy(calendarTime = "07:00", calendarZone = "UTC") } }, change = newText).plan.clocks)
    }

    @Test fun aRepeatingPlanThatRanMeanwhileDoesNotRunTwice() {
        for (plan in listOf(hourly, nine.copy(nextAtMs = now + 60_000))) {
            val book = saved(plan, meanwhile = { mark(claimDue(now + 60_000).single().key, Failed) }, change = newText)
            assertTrue(book.plan.nextAtMs > now + 60_000)
            assertTrue(book.claimDue(now + 60_001).isEmpty())
        }
        val other = saved(hourly, meanwhile = { mark(claimDue(now + 60_000).single().key, Failed) }) { copy(intervalMinutes = "30") }
        assertEquals("a really new interval wins", 1_800_000L, other.plan.intervalMs)
    }

    // ---- people and permission ----

    private val open = nine.copy(openPeople = listOf("ana"))
    private val answered: PlanBook.() -> Unit = { change { it.copy(people = it.people + ANA, openPeople = emptyList()) } }

    @Test fun aPersonChosenMeanwhileStays() {
        val plan = saved(open, meanwhile = answered) { copy(clock = "10:00") }.plan
        assertEquals(listOf(ANA) to emptyList<String>(), plan.people to plan.openPeople)
        assertFalse(plan.sendsAllowed)
    }

    @Test fun whoeverTheEditorChoosesWinsAndTwoAnswersNeverMix() {
        val plan = saved(open, meanwhile = answered) { copy(people = listOf(OTHER_ANA), openPeople = emptyList(), sendsAllowed = true) }.plan
        assertEquals(listOf(OTHER_ANA), plan.people)
        assertTrue("the user allowed exactly this", plan.sendsAllowed)
    }

    @Test fun permissionOnlyCountsForTheTextAndPeopleItWasGivenFor() {
        val known = nine.copy(people = listOf(ANA))
        fun allowed(start: TriggerDefinition, meanwhile: (TriggerDefinition) -> TriggerDefinition, change: PlanDraft.() -> PlanDraft) =
            saved(start, meanwhile = { change(meanwhile) }, change = change).plan.sendsAllowed
        val yes = known.copy(sendsAllowed = true)
        assertTrue("given meanwhile, nothing else changed", allowed(known, { yes }) { copy(clock = "10:00") })
        assertFalse("given for the old text", allowed(known, { yes }, newText))
        assertFalse("taken back meanwhile", allowed(yes, { known }, newText))
        assertFalse("taken back in the editor", allowed(yes, { it }) { copy(sendsAllowed = false) })
        assertFalse("given in the editor without seeing who joined", allowed(known, { it.copy(people = listOf(ANA, OTHER_ANA)) }) { copy(sendsAllowed = true) })
        assertFalse("new text by the editor, new person meanwhile", allowed(yes, { it.copy(people = listOf(ANA, OTHER_ANA)) }, newText))
        assertTrue("as today: the editor shows the text, the people and the switch", allowed(yes, { it }, newText))
    }

    @Test fun aNumberThatWasAllowedForAnotherTextIsNotCalled() {
        val call = nine.copy(preauthorizedCallNumber = "+919555511111")
        val changed: PlanBook.() -> Unit = { change { it.copy(goal = "call the other", preauthorizedCallNumber = "+919555522222") } }
        saved(call, meanwhile = changed, change = newText).plan.let { assertEquals("another", it.goal); assertNull(it.preauthorizedCallNumber) }
        saved(call, meanwhile = changed) { copy(clock = "10:00") }.plan.let { assertEquals("call the other" to "+919555522222", it.goal to it.preauthorizedCallNumber) }
    }

    @Test fun textConditionAndWindowFromMeanwhileStayEachForItself() {
        val plan = saved(nine, meanwhile = { change { it.copy(conditionGoal = "is it so", notifyWhen = ConditionNotify.EachTimeMet, cooldownMs = 60_000, idleOnly = true) } }) {
            copy(content = "another", executionWindow = com.shlok.ezer.core.trigger.PlanExecutionWindow.Custom) }.plan
        assertEquals("another", plan.goal); assertEquals("is it so", plan.conditionGoal); assertEquals(60_000L, plan.cooldownMs); assertTrue(plan.idleOnly)
        assertEquals(listOf(ExecutionWindow(1320, 120)), plan.executionWindows)
    }

    @Test fun aTaskAndAReminderDoNotMix() {
        val reminder: (TriggerDefinition) -> TriggerDefinition = { it.copy(goal = "drink", reminderText = "drink", people = emptyList(), sendsAllowed = false) }
        val start = nine.copy(people = listOf(ANA), sendsAllowed = true)
        saved(start, meanwhile = { change(reminder) }) { copy(clock = "10:00") }.plan.let {
            assertEquals("drink", it.reminderText); assertTrue(it.people.isEmpty()); assertEquals(listOf("10:00"), it.clocks) }
        saved(start, meanwhile = { change(reminder) }, change = newText).plan.let {
            assertNull(it.reminderText); assertEquals(listOf(ANA), it.people); assertFalse("the permission was gone", it.sendsAllowed) }
    }

    // ---- conditions ----

    private val check = once.copy(conditionGoal = "is it so", nextAtMs = now)

    @Test fun aOneTimeCheckThatIsEditedChecksAgainOnce() {
        for (openedAs in listOf(check, check.copy(enabled = false))) {
            val book = PlanBook(TriggerSnapshot(listOf(check), emptyList()))
            val slot = book.claimDue(now).single(); book.mark(slot.key, Dispatched)
            book.edit(openedAs.copy(goal = "another"), openedAs)
            assertEquals(Skipped, book.windows().single().state)
            val again = book.claimDue(now + 5).single()
            assertTrue(again.key != slot.key); assertEquals("another", book.plan.goal)
            assertTrue(book.claimDue(now + 60_000).isEmpty()); assertFalse(book.plan.enabled)
        }
    }

    @Test fun aOneTimeCheckIsNotRepeatedWhenItActedWasPausedOrLostItsCondition() {
        fun after(state: com.shlok.ezer.core.trigger.TriggerWindowState, edited: TriggerDefinition) = PlanBook(TriggerSnapshot(listOf(check.copy(enabled = false)), listOf(TriggerWindow("p", now, now, state = state))))
            .apply { edit(edited, check) }.plan.enabled
        assertFalse(after(ActionDispatched, check.copy(goal = "another")))
        assertFalse(after(Failed, check.copy(goal = "another")))
        assertFalse(after(Dispatched, check.copy(goal = "another", enabled = false)))
        assertFalse("without a condition it would act at once", after(Dispatched, check.copy(conditionGoal = null)))
    }

    @Test fun whatTheChecksFoundComesFromTheStoreAndEndsWithTheCondition() {
        val seen = nine.copy(conditionGoal = "is it so", lastConditionMet = false, lastValue = "2", baselineValue = "1", baselineAtMs = 1, lastFiredAtMs = 1)
        val newer = seen.copy(lastConditionMet = true, lastValue = "3", baselineValue = "3", baselineAtMs = 9, lastFiredAtMs = 9)
        assertEquals(newer.copy(calendarTime = "10:00", nextAtMs = now + 3_600_000), saved(seen, meanwhile = { change { newer } }) { copy(clock = "10:00") }.plan)
        for (change in listOf<PlanDraft.() -> PlanDraft>({ copy(condition = "other") }, { copy(condition = "") }, { copy(notifyWhen = ConditionNotify.EachTimeMet) }, { copy(cooldownMinutes = "5") })) {
            val plan = saved(seen, change = change).plan
            assertEquals(listOf(null, null, null, null, null), listOf(plan.lastConditionMet, plan.lastValue, plan.baselineValue, plan.baselineAtMs, plan.lastFiredAtMs))
        }
        assertNull(saved(seen.copy(cooldownMs = 60_000)) { copy(condition = "") }.plan.cooldownMs)
    }
}
