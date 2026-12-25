package com.shlok.ezer.core.engine.trigger

import com.shlok.ezer.core.person.Person
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerWindow

/**
 * One edit against the plan as it is stored now. [original] is the plan as the editor saw it. What the editor did not change stays as it
 * is stored, so a run, a pause, a move or an answer that came meanwhile is not lost. What both changed goes to the editor.
 */
internal class PlanMerge(private val stored: TriggerDefinition, private val edited: TriggerDefinition, private val original: TriggerDefinition?,
    private val windows: List<TriggerWindow>) {

    /** The next time of a calendar plan follows from its rule, so only the rule tells whether the editor changed the schedule. */
    private val sameSchedule = original != null && edited.sameRule(original) && (edited.calendarTime != null || edited.nextAtMs == original.nextAtMs)

    fun result(): TriggerDefinition {
        val content = if (original == null || stored == original) edited else content(original)
        val plan = schedule(content).copy(enabled = enabled()).withHistoryOf(stored)
        return when {
            plan.repeats -> plan
            losesItsCheck(plan) -> plan.copy(enabled = true, nextAtMs = windows.freeFrom(plan.id, plan.nextAtMs))
            plan.enabled && plan.nextAtMs != stored.nextAtMs -> plan.copy(nextAtMs = windows.freeFrom(plan.id, plan.nextAtMs))
            else -> plan
        }
    }

    private fun content(original: TriggerDefinition): TriggerDefinition {
        fun <T> pick(field: (TriggerDefinition) -> T): T = if (field(edited) == field(original)) field(stored) else field(edited)
        val base = edited.copy(idleOnly = pick { it.idleOnly })
        val sameText = edited.shownText == original.shownText && edited.isReminder == original.isReminder
        // A task on one side and a reminder on the other do not mix.
        if (edited.isReminder != stored.isReminder) {
            val untouched = sameText && edited.withContentOf(original) == edited.copy(goal = original.goal)
            return if (untouched) base.withContentOf(stored) else base.copy(sendsAllowed = edited.sendsAllowed && !stored.tookBack(original))
        }
        val text = (if (sameText) stored else edited).let { it.goal to it.reminderText }
        if (text.second != null) return base.copy(goal = text.first, reminderText = text.second).withoutTaskParts()
        val condition = pick { it.conditionGoal }
        val window = pick { it.executionWindowZone to it.executionWindows }
        val people = people(original)
        val call = pick { it.preauthorizedCallNumber }
        fun TriggerDefinition.hasThisText() = goal == text.first
        // A yes counts for the text and the people it was given for, and only while nobody took it back.
        fun TriggerDefinition.saysYes() = sendsAllowed && hasThisText() && this.people == people.first
        return base.copy(goal = text.first, reminderText = null,
            conditionGoal = condition, notifyWhen = pick { it.notifyWhen }, cooldownMs = pick { it.cooldownMs }.takeIf { condition != null },
            executionWindowZone = window.first, executionWindows = window.second,
            preauthorizedCallNumber = call.takeIf { listOf(edited, stored).any { it.preauthorizedCallNumber == call && it.hasThisText() } },
            people = people.first, openPeople = people.second,
            sendsAllowed = edited.saysYes() && !stored.tookBack(original) || stored.saysYes() && !edited.tookBack(original))
    }

    /** A reminder shows its own text, a task its goal. */
    private val TriggerDefinition.shownText: String get() = reminderText ?: goal
    private val TriggerDefinition.isReminder: Boolean get() = reminderText != null

    /** The people and the names that are still open. */
    private fun people(original: TriggerDefinition): Pair<List<Person>, List<String>> {
        if (edited.people == original.people && edited.openPeople == original.openPeople) return stored.people to stored.openPeople
        val left = edited.people - (original.people - stored.people.toSet()).toSet()
        // The same name may have been settled on both sides. It never becomes two people, so then only the editor counts.
        if (edited.openPeople != original.openPeople) return left to (edited.openPeople + (stored.openPeople - original.openPeople.toSet())).distinct()
        return (left + (stored.people - original.people.toSet())).distinct() to stored.openPeople
    }

    /** A reminder is only its text and its time. */
    private fun TriggerDefinition.withoutTaskParts() = copy(conditionGoal = null, cooldownMs = null, executionWindowZone = null, executionWindows = emptyList(),
        preauthorizedCallNumber = null, people = emptyList(), openPeople = emptyList(), sendsAllowed = false)

    private fun TriggerDefinition.tookBack(original: TriggerDefinition) = original.sendsAllowed && !sendsAllowed

    /** What the plan does, without when it does it. */
    private fun TriggerDefinition.withContentOf(o: TriggerDefinition) = copy(goal = o.goal, reminderText = o.reminderText,
        conditionGoal = o.conditionGoal, notifyWhen = o.notifyWhen, cooldownMs = o.cooldownMs,
        executionWindowZone = o.executionWindowZone, executionWindows = o.executionWindows, preauthorizedCallNumber = o.preauthorizedCallNumber,
        people = o.people, openPeople = o.openPeople, sendsAllowed = o.sendsAllowed)

    private fun schedule(plan: TriggerDefinition): TriggerDefinition {
        if (original == null || stored.sameRule(original) && stored.nextAtMs == original.nextAtMs) return plan
        if (!sameSchedule) return if (listOf(edited, original, stored).all { it.calendarTime == null } && edited.nextAtMs == original.nextAtMs) sameStart(plan) else plan
        return plan.copy(nextAtMs = stored.nextAtMs, intervalMs = stored.intervalMs, calendarTime = stored.calendarTime,
            calendarTimes = stored.calendarTimes, calendarZone = stored.calendarZone, calendarDays = stored.calendarDays)
    }

    /** Only the interval is new. The time goes on from the last run, or stays where somebody moved it. */
    private fun sameStart(plan: TriggerDefinition): TriggerDefinition =
        plan.copy(nextAtMs = if (plan.slotTaken(windows)) plan.freeDueAfter(plan.nextAtMs, windows) ?: plan.nextAtMs else stored.nextAtMs)

    private fun enabled(): Boolean = when {
        original == null || edited.enabled != original.enabled -> edited.enabled
        // It had its only run while the editor was open, and the editor gives it a new time.
        !sameSchedule && !stored.enabled && stored.endedByRunning(windows) -> edited.enabled
        else -> stored.enabled
    }

    /**
     * Every edit calls off a check that is going on. The turn of a one-time plan is not used up by that: it checks once more with the
     * new text. Without a condition it stays off, because then it would act at once.
     */
    private fun losesItsCheck(plan: TriggerDefinition): Boolean {
        val pausedByEditor = !edited.enabled && original?.enabled != false
        return !pausedByEditor && !stored.repeats && stored.conditionGoal != null && plan.conditionGoal != null &&
            plan.nextAtMs == stored.nextAtMs && windows.at(stored.id, stored.nextAtMs)?.state?.isCheck == true
    }
}

/** What the checks found so far goes on as long as the plan still checks and reports the same thing. */
internal fun TriggerDefinition.withHistoryOf(before: TriggerDefinition?): TriggerDefinition {
    val same = before != null && conditionGoal == before.conditionGoal && notifyWhen == before.notifyWhen && cooldownMs == before.cooldownMs &&
        reminderText == before.reminderText
    val history = before.takeIf { same }
    return copy(lastConditionMet = history?.lastConditionMet, lastValue = history?.lastValue, baselineValue = history?.baselineValue,
        baselineAtMs = history?.baselineAtMs, lastFiredAtMs = history?.lastFiredAtMs)
}
