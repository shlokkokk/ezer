package com.shlok.ezer.core.engine.trigger

import com.shlok.ezer.core.trigger.TriggerDefinition
import java.time.ZoneId

/** Every clock of a calendar plan. Older files only have the single one. */
internal val TriggerDefinition.clocks: List<String> get() = calendarTimes.ifEmpty { listOfNotNull(calendarTime) }

internal val TriggerDefinition.repeats: Boolean get() = intervalMs != null || calendarTime != null

/** False for a plan from a file whose clock or time zone this phone does not know. Such a plan waits, and the others go on. */
fun TriggerDefinition.hasReadableTime(): Boolean = calendarTime == null || runCatching {
    ZoneId.of(calendarZone.orEmpty())
    clocks.forEach(::clockOf)
}.isSuccess

/** The first time of a repeating plan after [afterMs], or null for a one-time plan and for one that cannot be read. */
internal fun TriggerDefinition.dueAfter(afterMs: Long): Long? {
    val interval = intervalMs
    return when {
        calendarTime != null -> runCatching { nextCalendarAt(clocks, calendarZone.orEmpty(), calendarDays, afterMs) }.getOrNull()
        interval == null -> null
        nextAtMs > afterMs -> nextAtMs
        else -> plusOrMax(nextAtMs, (afterMs - nextAtMs) / interval + 1, interval)
    }
}

/** [from] + [steps] * [step], or the last possible moment when that is too much. */
internal fun plusOrMax(from: Long, steps: Long, step: Long): Long =
    runCatching { Math.addExact(from, Math.multiplyExact(steps, step)) }.getOrDefault(Long.MAX_VALUE)

/** Two plans with the same rule, whatever their next time is. */
internal fun TriggerDefinition.sameRule(o: TriggerDefinition): Boolean =
    intervalMs == o.intervalMs && clocks == o.clocks && calendarZone == o.calendarZone && calendarDays.toSet() == o.calendarDays.toSet()

/** The next [count] moments at which the plan runs, with its execution windows. Whether it is on does not matter. */
fun upcoming(def: TriggerDefinition, afterMs: Long, count: Int): List<Long> {
    if (count <= 0 || !def.hasReadableTime()) return emptyList()
    if (!def.repeats) return listOfNotNull(if (def.hasWindow) def.opensAt(maxOf(def.nextAtMs, afterMs)) else def.nextAtMs)
    // With a window an overdue run is still waiting. Without one it is running already.
    val first = if (def.hasWindow || def.nextAtMs >= afterMs) maxOf(def.nextAtMs, afterMs) else def.dueAfter(afterMs - 1)
    return generateSequence(first?.let(def::opensAt)) { run -> def.dueAfter(run)?.takeIf { it > run }?.let(def::opensAt) }.take(count).toList()
}
