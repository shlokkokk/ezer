package com.shlok.ezer.core.engine.trigger

import com.shlok.ezer.core.trigger.CONDITION_PLAN_DISABLED
import com.shlok.ezer.core.trigger.CONDITION_PLAN_EDITED
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerWindow
import com.shlok.ezer.core.trigger.TriggerWindowState
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Whether the ledger already has the plan's current next time. That time never runs again. */
fun TriggerDefinition.slotTaken(windows: List<TriggerWindow>): Boolean = windows.at(id, nextAtMs) != null

/** A one-time plan that had its turn. One whose check was called off before it did anything still has it. */
internal fun TriggerDefinition.isUsedUp(windows: List<TriggerWindow>): Boolean {
    val slot = windows.at(id, nextAtMs) ?: return false
    return !repeats && !(slot.state == TriggerWindowState.Skipped && (slot.reason == CONDITION_PLAN_EDITED || slot.reason == CONDITION_PLAN_DISABLED))
}

/** Off because it ran, not because somebody paused it. */
internal fun TriggerDefinition.endedByRunning(windows: List<TriggerWindow>): Boolean =
    !repeats && windows.at(id, nextAtMs)?.let { it.state != TriggerWindowState.Skipped || it.reason != CONDITION_PLAN_DISABLED } == true

/** Whether the switch of the plan does anything. */
fun TriggerDefinition.canToggle(windows: List<TriggerWindow>): Boolean = enabled || hasReadableTime() && !isUsedUp(windows)

/** The plan switched on, or null when it had its only run or cannot be read. What passed while it was off is not made up. */
internal fun TriggerDefinition.turnedOn(windows: List<TriggerWindow>, nowMs: Long): TriggerDefinition? = when {
    !hasReadableTime() || isUsedUp(windows) -> null
    !repeats -> copy(enabled = true, nextAtMs = windows.freeFrom(id, nextAtMs))
    enabled || (nextAtMs > nowMs && !slotTaken(windows)) -> copy(enabled = true)
    else -> freeDueAfter(maxOf(nowMs, nextAtMs.takeIf { slotTaken(windows) } ?: nowMs), windows)?.let { copy(enabled = true, nextAtMs = it) }
}

/**
 * Moves the next run to [nextAtMs]. For a calendar plan the clock that was due moves with it, the other clocks and the days stay.
 * A one-time plan that ran comes back, a paused plan stays paused.
 */
fun TriggerDefinition.rescheduledTo(nextAtMs: Long, windows: List<TriggerWindow>): TriggerDefinition {
    val moved = copy(nextAtMs = windows.freeFrom(id, nextAtMs), enabled = enabled || endedByRunning(windows))
    if (calendarTime == null || !hasReadableTime()) return moved
    val zone = ZoneId.of(calendarZone)
    val target = formatPlanClock(Instant.ofEpochMilli(nextAtMs).atZone(zone).toLocalTime())
    val left = dueClock(zone)?.let { clocks - it } ?: if (clocks.size == 1) emptyList() else clocks
    val times = normalizedCalendarTimes(left + target)
    return moved.copy(calendarTime = times.first(), calendarTimes = times)
}

/** The clock that the current next time stands for, also when it is the second of a repeated hour or was moved by a gap. */
private fun TriggerDefinition.dueClock(zone: ZoneId): String? {
    val next = Instant.ofEpochMilli(nextAtMs).atZone(zone).truncatedTo(ChronoUnit.MINUTES)
    return clocks.firstOrNull { momentOf(next.toLocalDate(), clockOf(it), zone) == next.toInstant().toEpochMilli() }
        ?: clocks.firstOrNull { clockOf(it) == next.toLocalTime() }
}

/** An edit that gives a one-time plan a new time after it ran turns it on again. */
fun TriggerDefinition.reopenedIfRanAndMoved(original: TriggerDefinition, windows: List<TriggerWindow>): TriggerDefinition =
    if (!enabled && nextAtMs != original.nextAtMs && original.endedByRunning(windows)) copy(enabled = true) else this
