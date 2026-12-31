package com.shlok.ezer.core.engine.trigger

import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerSnapshot
import com.shlok.ezer.core.trigger.TriggerWindow
import com.shlok.ezer.core.trigger.TriggerWindowState

internal const val NOT_CONFIRMED = "process restarted before dispatch confirmation"

internal val TriggerWindowState.isActive: Boolean
    get() = this == TriggerWindowState.Claimed || this == TriggerWindowState.Dispatched || this == TriggerWindowState.ActionDispatched

internal val TriggerWindowState.isFinal: Boolean
    get() = this == TriggerWindowState.Delivered || this == TriggerWindowState.Skipped || this == TriggerWindowState.Failed

/** A check that has not led to an action yet. It can be dropped without anything being half done. */
internal val TriggerWindowState.isCheck: Boolean get() = this == TriggerWindowState.Claimed || this == TriggerWindowState.Dispatched

internal fun Collection<TriggerWindow>.activeIn(id: String): Boolean = any { it.triggerId == id && it.state.isActive }

internal fun Collection<TriggerWindow>.at(id: String, dueAtMs: Long): TriggerWindow? = firstOrNull { it.triggerId == id && it.dueAtMs == dueAtMs }

/** [fromMs], or the first millisecond after it that the plan has no slot for. */
internal fun Collection<TriggerWindow>.freeFrom(id: String, fromMs: Long): Long {
    val taken = filter { it.triggerId == id }.mapTo(HashSet()) { it.dueAtMs }
    return generateSequence(fromMs) { it + 1 }.first { it !in taken }
}

/** The first time after [afterMs] that has no slot yet. */
internal fun TriggerDefinition.freeDueAfter(afterMs: Long, windows: Collection<TriggerWindow>): Long? =
    generateSequence(dueAfter(afterMs)) { due -> dueAfter(due)?.takeIf { it > due } }.firstOrNull { windows.at(id, it) == null }

/** How often in a row the plan failed before the run [currentKey]. Skipped checks do not count, a success or an unclear end stops it. */
fun failureStreakBefore(windows: List<TriggerWindow>, currentKey: String): Int {
    val current = windows.firstOrNull { it.key == currentKey } ?: return 0
    return windows.filter { it.triggerId == current.triggerId && it.dueAtMs < current.dueAtMs }.sortedByDescending { it.dueAtMs }
        .takeWhile { it.state != TriggerWindowState.Delivered && it.state != TriggerWindowState.Unknown }
        .count { it.state == TriggerWindowState.Failed }
}

/** The last runs of one plan, by the time they really ran, newest first. */
fun TriggerSnapshot.recentRuns(triggerId: String, limit: Int): List<TriggerWindow> = windows.filter { it.triggerId == triggerId }
    .sortedWith(compareByDescending<TriggerWindow> { it.claimedAtMs }.thenByDescending { it.dueAtMs }).take(limit.coerceAtLeast(0))
