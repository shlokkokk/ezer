package com.shlok.ezer.core.trigger

/**
 * The edit as changes against [original], the plan when the editor opened, put on [stored], the plan as it is now.
 * What the user left alone keeps what happened meanwhile: a run, a pause, a moved time, a chosen person.
 */
internal fun TriggerDefinition.mergedInto(stored: TriggerDefinition, original: TriggerDefinition, windows: List<TriggerWindow>): TriggerDefinition {
    if (stored == original) return this
    val edited = this
    fun <T> pick(part: (TriggerDefinition) -> T): T = part(edited).let { if (it == part(original)) part(stored) else it }

    // The editor saves the text of a reminder as its goal too, which is no change by the user.
    val sameText = reminderText == original.reminderText && (goal == original.goal || goal == original.reminderText)
    // Running turns a one-time plan off. A new time chosen in the editor is a new run, not a pause to keep.
    val ranMeanwhile = original.enabled && original.isOnce && original.slotTaken(windows)
    val newTime = nextAtMs != original.nextAtMs || intervalMs != null || calendarTime != null
    val merged = withLatestSchedule(original, stored, windows).copy(
        goal = if (sameText) stored.goal else goal,
        reminderText = if (sameText) stored.reminderText else reminderText,
        enabled = if (ranMeanwhile && newTime) enabled else pick { it.enabled },
        idleOnly = pick { it.idleOnly },
        conditionGoal = pick { it.conditionGoal },
        notifyWhen = pick { it.notifyWhen },
        cooldownMs = pick { it.cooldownMs },
        executionWindowZone = pick { it.executionWindowZone to it.executionWindows }.first,
        executionWindows = pick { it.executionWindowZone to it.executionWindows }.second,
    )
    if (merged.reminderText != null) return merged.copy(conditionGoal = null, cooldownMs = null, executionWindowZone = null,
        executionWindows = emptyList(), preauthorizedCallNumber = null, people = emptyList(), openPeople = emptyList(), sendsAllowed = false)

    val settled = original.openPeople - stored.openPeople.toSet()
    // The same name settled in both places must not write to two people: the choice in the editor counts.
    val settledTwice = (original.openPeople - openPeople.toSet()).any { it in settled }
    val chosen = if (settledTwice) emptyList() else stored.people - original.people.toSet()
    val people = (people - (original.people - stored.people.toSet()).toSet() + chosen).distinct()

    // A permission holds only for the text and the people it was given for, and taking it back always counts.
    fun covers(plan: TriggerDefinition) = plan.sendsAllowed && plan.goal == merged.goal && plan.people.containsAll(people)
    val takenBack = original.sendsAllowed && !(sendsAllowed && stored.sendsAllowed)
    val callChanged = preauthorizedCallNumber != original.preauthorizedCallNumber
    return merged.copy(
        people = people,
        openPeople = (openPeople - settled.toSet() + (stored.openPeople - original.openPeople.toSet())).distinct(),
        sendsAllowed = people.isNotEmpty() && !takenBack && (covers(edited) || covers(stored)),
        preauthorizedCallNumber = if (!callChanged) stored.preauthorizedCallNumber
            else preauthorizedCallNumber.takeIf { merged.goal == goal && merged.conditionGoal == conditionGoal },
    )
}

private fun TriggerDefinition.withLatestSchedule(original: TriggerDefinition, stored: TriggerDefinition, windows: List<TriggerWindow>): TriggerDefinition {
    val zone = calendarZone
    if (zone != null) {
        if (!original.matchesCalendarRule(calendarClocks(), zone, calendarDays)) return this
        if (stored.nextAtMs == original.nextAtMs && stored.matchesCalendarRule(calendarClocks(), zone, calendarDays)) return this
    } else {
        if (original.calendarTime != null || nextAtMs != original.nextAtMs || (intervalMs == null) != (original.intervalMs == null)) return this
        // Only the interval is new: it goes on from the last run, or from the time the plan was moved to.
        if (intervalMs != original.intervalMs) return copy(nextAtMs = when {
            !original.slotTaken(windows) -> stored.nextAtMs
            else -> nextTimeAfter(windows.filter { it.triggerId == id }.maxOf { it.claimedAtMs }.coerceAtLeast(nextAtMs))
        })
    }
    return copy(
        nextAtMs = stored.nextAtMs,
        intervalMs = stored.intervalMs,
        calendarTime = stored.calendarTime,
        calendarTimes = stored.calendarTimes,
        calendarZone = stored.calendarZone,
        calendarDays = stored.calendarDays,
    )
}
