package com.shlok.ezer.core.engine.trigger

import com.shlok.ezer.core.trigger.PlanDraft
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerSnapshot
import com.shlok.ezer.core.trigger.TriggerStore
import com.shlok.ezer.core.trigger.TriggerWindowState
import com.shlok.ezer.core.person.Person
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The decisions for the old part, asked of the new one. Something happens to the plan while the editor is open. Saving changes only what the user changed there. */
class SameDecisionsEditTest {
    private val hour = 3_600_000L
    private val opened = 1_800_000_000_000L
    private val due = opened + 60_000
    private val once = TriggerDefinition("p", "t", "old", due)
    private val leo = Person("Leo Hart", listOf("+91 95555 55555"), "7")
    private val max = Person("Max", listOf("+91 94444 44444"), "8")

    /** Opens [plan], lets [meanwhile] happen, then saves what [change] did in the editor. */
    private fun save(plan: TriggerDefinition, at: Long = opened + 1_000, meanwhile: (PlanBook) -> Unit,
        change: (PlanDraft) -> PlanDraft): PlanBook {
        val store = PlanBook(TriggerSnapshot(listOf(plan), emptyList()))
        val original = store.get(plan.id)!!
        meanwhile(store)
        assertTrue(store.edit(editedTrigger(change(original.toPlanDraft()), original, "x", "x", at), original))
        return store
    }
    private fun PlanBook.plan() = get("p")!!
    private fun PlanBook.change(f: (TriggerDefinition) -> TriggerDefinition) = upsert(f(plan()))
    private fun engine(store: TriggerStore, sent: MutableList<String> = mutableListOf()) = PlanRunner(store, {}) { t, w -> sent += "${w.dueAtMs}:${t.goal}" }

    @Test fun aOneTimePlanThatRanAndFailedMeanwhileIsNotShownAsOn() {
        val ran = { s: PlanBook -> engine(s).fire(due); s.mark("p:$due", TriggerWindowState.Failed); Unit }
        val text = save(once, due + 1_000, ran) { it.copy(content = "new") }.plan()
        assertEquals("new" to false, text.goal to text.enabled)

        val moved = save(once, due + 1_000, ran) { it.copy(firstAt = formatPlanEditorTime(due + hour, it.zone)) }
        assertTrue("a new time chosen in the editor runs", moved.plan().enabled)
        assertFalse(moved.plan().slotTaken(moved.windows()))
    }

    @Test fun aPauseMadeMeanwhileStays() {
        for (plan in listOf(once, once.copy(intervalMs = hour), once.copy(calendarTime = "09:00", calendarZone = "UTC"))) {
            val pause = { s: PlanBook -> assertTrue(engine(s).setEnabled("p", false, opened)) }
            assertFalse(save(plan, meanwhile = pause) { it.copy(content = "new") }.plan().enabled)
            assertFalse(save(plan, meanwhile = pause) {
                it.copy(firstAt = formatPlanEditorTime(due + hour, it.zone), clock = if (plan.calendarTime == null) it.clock else "10:00") }.plan().enabled)
        }
        val ranThenPaused = save(once.copy(intervalMs = hour), due + 1_000, { s ->
            engine(s).fire(due); s.mark("p:$due", TriggerWindowState.Delivered); engine(s).setEnabled("p", false, due)
        }) { it.copy(firstAt = formatPlanEditorTime(due + 2 * hour, it.zone)) }
        assertFalse(ranThenPaused.plan().enabled)
    }

    @Test fun aPlanSwitchedOnMeanwhileStaysOn() {
        val store = save(once.copy(enabled = false), meanwhile = { engine(it).setEnabled("p", true, opened) }) { it.copy(content = "new") }
        assertTrue(store.plan().enabled)
    }

    @Test fun aTimeMovedMeanwhileStaysUnlessTheEditorChangedIt() {
        val moved = due + 5 * hour
        val move = { s: PlanBook -> s.change { it.rescheduledTo(moved, s.windows()) } }
        assertEquals(moved, save(once, meanwhile = move) { it.copy(content = "new") }.plan().nextAtMs)
        val here = save(once, meanwhile = move) { it.copy(firstAt = formatPlanEditorTime(due + hour, it.zone)) }.plan()
        assertEquals((due + hour) / 60_000, here.nextAtMs / 60_000)
        val every = save(once, meanwhile = { s -> s.change { it.copy(nextAtMs = moved, intervalMs = hour) } }) { it.copy(content = "new") }.plan()
        assertEquals(moved to hour, every.nextAtMs to every.intervalMs)
    }

    @Test fun aPersonChosenMeanwhileStays() {
        val plan = once.copy(intervalMs = hour, openPeople = listOf("leo"))
        val choose = { s: PlanBook -> s.change { it.copy(people = it.people + leo, openPeople = emptyList()) } }
        save(plan, meanwhile = choose) { it.copy(content = "new") }.plan().let {
            assertEquals(listOf(leo), it.people); assertTrue(it.openPeople.isEmpty()); assertFalse(it.sendsAllowed)
        }
        save(plan, meanwhile = choose) { it.copy(people = listOf(max)) }.plan().let {
            assertEquals(listOf(max, leo), it.people); assertTrue(it.openPeople.isEmpty())
        }
        val both = save(plan, meanwhile = choose) { it.copy(people = listOf(max), openPeople = emptyList()) }.plan()
        assertEquals("one name never becomes two people", listOf(max), both.people)
        val reminder = save(plan, meanwhile = choose) { it.copy(reminder = true) }.plan()
        assertTrue(reminder.people.isEmpty())
    }

    @Test fun aPersonTakenOffMeanwhileDoesNotComeBack() {
        val plan = once.copy(people = listOf(leo, max), sendsAllowed = true)
        val saved = save(plan, meanwhile = { s -> s.change { it.copy(people = listOf(max), sendsAllowed = false) } }) { it.copy(content = "new") }.plan()
        assertEquals(listOf(max) to false, saved.people to saved.sendsAllowed)
    }

    @Test fun thePermissionToSendNeverCoversATextOrAPersonItWasNotGivenFor() {
        val plan = once.copy(intervalMs = hour, people = listOf(max), openPeople = listOf("leo"))
        val choose = { s: PlanBook -> s.change { it.copy(people = it.people + leo, openPeople = emptyList()) } }
        assertFalse(save(plan, meanwhile = choose) { it.copy(sendsAllowed = true) }.plan().sendsAllowed)
        assertFalse(save(plan, meanwhile = { s -> s.change { it.copy(goal = "other") } }) { it.copy(sendsAllowed = true) }.plan().sendsAllowed)
        assertFalse(save(plan, meanwhile = { s -> s.change { it.copy(goal = "other", sendsAllowed = true) } }) { it.copy(content = "new") }.plan().sendsAllowed)
        assertTrue(save(plan, meanwhile = { s -> s.change { it.copy(lastValue = "1") } }) { it.copy(sendsAllowed = true) }.plan().sendsAllowed)
        val allowed = plan.copy(sendsAllowed = true)
        assertTrue(save(allowed, meanwhile = choose) { it.copy(whenIdle = true) }.plan().sendsAllowed)
        assertFalse(save(allowed, meanwhile = choose) { it.copy(sendsAllowed = false) }.plan().sendsAllowed)
        val call = save(once, meanwhile = { s -> s.change { it.copy(goal = "other") } }) { it.copy(preauthorizedCallNumber = "+12025550123") }.plan()
        assertNull(call.preauthorizedCallNumber)
    }

    @Test fun aTextChangedMeanwhileStaysWhenOnlyTheTimeWasEdited() {
        val store = save(once.copy(conditionGoal = "rain"), meanwhile = { s -> s.change { it.copy(goal = "from chat", conditionGoal = "snow", idleOnly = true) } }) {
            it.copy(firstAt = formatPlanEditorTime(due + hour, it.zone))
        }.plan()
        assertEquals(listOf("from chat", "snow", true), listOf(store.goal, store.conditionGoal, store.idleOnly))
        assertEquals((due + hour) / 60_000, store.nextAtMs / 60_000)
        val reminder = once.copy(goal = "g", reminderText = "drink")
        val said = save(reminder, meanwhile = { s -> s.change { it.copy(reminderText = "drink tea") } }) { it.copy(firstAt = formatPlanEditorTime(due + hour, it.zone)) }.plan()
        assertEquals("drink tea", said.reminderText)
    }

    @Test fun aOneTimeCheckCancelledByAnEditIsDoneOnceMoreWithTheNewText() {
        val check = once.copy(conditionGoal = "rain")
        val sent = mutableListOf<String>()
        val store = save(check, due + 1_000, { engine(it, sent).fire(due) }) { it.copy(content = "new") }
        assertEquals(TriggerWindowState.Skipped, store.windows().single().state)
        assertFalse("the late answer counts for nothing", store.mark("p:$due", TriggerWindowState.ActionDispatched))
        engine(store, sent).fire(due + 2_000)
        engine(store, sent).fire(due + 3_000)
        assertEquals(listOf("$due:old", "${due + 1}:new"), sent)

        // The same when the editor was opened during the check: the plan already looks off then.
        val during = store.plan()
        assertFalse(during.enabled)
        assertTrue(store.edit(editedTrigger(during.toPlanDraft().copy(content = "again"), during, "x", "x", due + 4_000), during))
        engine(store, sent).fire(due + 5_000)
        assertEquals("${due + 2}:again", sent.last())
    }

    @Test fun anActionThatStartedOrAPauseIsNotRepeatedByAnEdit() {
        val check = once.copy(conditionGoal = "rain")
        val acting = save(check, due + 1_000, { engine(it).fire(due); it.mark("p:$due", TriggerWindowState.ActionDispatched) }) { it.copy(content = "new") }
        assertFalse(acting.plan().enabled)
        val unclear = save(check, due + 1_000, { engine(it).fire(due); it.mark("p:$due", TriggerWindowState.Unknown) }) { it.copy(content = "new") }
        assertFalse(unclear.plan().enabled)
        val paused = save(check, due + 1_000, { engine(it).fire(due); engine(it).setEnabled("p", false, due) }) { it.copy(content = "new") }
        assertFalse(paused.plan().enabled)
    }

    @Test fun anOverdueIntervalPlanCanGetAnotherInterval() {
        val every = once.copy(intervalMs = hour)
        val paused = save(every.copy(enabled = false), due + 5 * hour, {}) { it.copy(intervalMinutes = "30") }
        assertEquals(hour / 2 to false, paused.plan().intervalMs to paused.plan().enabled)
        assertTrue(engine(paused).setEnabled("p", true, due + 5 * hour))
        assertEquals(due + 5 * hour + hour / 2, paused.plan().nextAtMs)

        val sent = mutableListOf<String>()
        val ran = save(every, due + 2_000, { engine(it, sent).fire(due + 1_000); it.mark("p:$due", TriggerWindowState.Delivered) }) { it.copy(intervalMinutes = "30") }
        assertEquals(due + hour / 2, ran.plan().nextAtMs)
        val moved = save(every, due + 2_000, { s -> s.change { it.copy(nextAtMs = due + 9 * hour) } }) { it.copy(intervalMinutes = "30") }
        assertEquals(due + 9 * hour, moved.plan().nextAtMs)
    }
}
