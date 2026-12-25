package com.shlok.ezer.core.engine.trigger

import com.shlok.ezer.core.trigger.CONDITION_PLAN_DISABLED
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerStore
import com.shlok.ezer.core.trigger.TriggerWindow
import com.shlok.ezer.core.trigger.TriggerWindowState
import java.time.Instant
import java.time.ZoneId

/**
 * Decides which plans run and when the phone has to wake up next. It keeps nothing itself. The app has one alarm for all plans, so every
 * call that changes something ends with setting it, also when a plan made trouble.
 */
class PlanRunner(
    private val store: TriggerStore,
    private val scheduleAlarm: (Long?) -> Unit,
    private val isIdle: () -> Boolean = { true },
    private val idleRetryMs: Long = 60_000L,
    private val dispatch: (TriggerDefinition, TriggerWindow) -> Unit,
) {
    /** Starts everything that is due. Each plan is claimed right before it starts, so a crash leaves the others to run later. */
    fun fire(nowMs: Long) {
        val idle = isIdle()
        val trouble = Trouble()
        store.all().filter { it.isDue(nowMs, idle) }.forEach { due ->
            trouble.guard { store.claimDue(nowMs) { it.id == due.id && it.isDue(nowMs, idle) }.forEach(::start) }
        }
        rearm(nowMs, trouble)
    }

    private fun TriggerDefinition.isDue(nowMs: Long, idle: Boolean) = enabled && nextAtMs <= nowMs && (idle || !idleOnly) && opensAt(nowMs) == nowMs

    private fun start(slot: TriggerWindow) {
        val plan = store.get(slot.triggerId) ?: return
        try {
            dispatch(plan, slot)
        } catch (e: Exception) {
            // It may have started all the same, so it is not tried again.
            store.mark(slot.key, TriggerWindowState.Unknown, e::class.simpleName)
            return
        }
        // Whatever the callback already said about the slot stays.
        val now = store.windows().firstOrNull { it.key == slot.key } ?: return
        if (now.state == TriggerWindowState.Claimed || now.reason == NOT_CONFIRMED) store.mark(slot.key, TriggerWindowState.Dispatched)
    }

    fun rearm(nowMs: Long) = rearm(nowMs, Trouble())

    private fun rearm(nowMs: Long, trouble: Trouble) {
        store.windows().filter { it.state == TriggerWindowState.Claimed }
            .forEach { trouble.guard { store.mark(it.key, TriggerWindowState.Unknown, NOT_CONFIRMED) } }
        store.all().forEach { plan -> trouble.guard { plan.unstuck(nowMs)?.let(store::upsert) } }
        val idle = isIdle()
        val windows = store.windows()
        val next = store.all().mapNotNull { it.wakeAt(windows, nowMs, idle) }.minOrNull()
        // A store that cannot save must not wake the phone again and again.
        scheduleAlarm(if (trouble.first == null) next else next?.coerceAtLeast(plusOrMax(nowMs, 1, idleRetryMs)))
        trouble.first?.let { throw it }
    }

    /** A plan whose next time already had its run would wait forever: it goes on, or is shown as over. Nothing is made up. */
    private fun TriggerDefinition.unstuck(nowMs: Long): TriggerDefinition? {
        val windows = store.windows()
        if (!repeats && !enabled || !slotTaken(windows) || windows.activeIn(id)) return null
        return if (repeats) freeDueAfter(maxOf(nowMs, nextAtMs), windows)?.let { copy(nextAtMs = it) } else copy(enabled = false)
    }

    private fun TriggerDefinition.wakeAt(windows: List<TriggerWindow>, nowMs: Long, idle: Boolean): Long? {
        val later = plusOrMax(nowMs, 1, idleRetryMs)
        return when {
            !enabled || !hasReadableTime() -> null
            windows.activeIn(id) -> later
            slotTaken(windows) -> null
            else -> opensAt(maxOf(nextAtMs, if (idleOnly && !idle) later else nowMs))
        }
    }

    /** False when nothing changed: the plan is gone, had its only run, or its time cannot be read. */
    fun setEnabled(id: String, enabled: Boolean, nowMs: Long): Boolean {
        val plan = store.get(id) ?: return false
        val windows = store.windows()
        val switched = if (enabled) plan.turnedOn(windows, nowMs) ?: return false else plan.copy(enabled = false)
        val trouble = Trouble()
        trouble.guard { store.upsert(switched) }
        if (!enabled && plan.conditionGoal != null) windows.filter { it.triggerId == id && it.state.isCheck }
            .forEach { trouble.guard { store.mark(it.key, TriggerWindowState.Skipped, CONDITION_PLAN_DISABLED) } }
        rearm(nowMs, trouble)
        return true
    }

    /** The phone moved from [fromZone] to [toZone]. Plans that followed the phone keep their clock on the wall. */
    fun rezone(nowMs: Long, fromZone: String, toZone: ZoneId) {
        if (fromZone == toZone.id) return
        val trouble = Trouble()
        store.all().forEach { plan ->
            val moved = plan.withWindowIn(fromZone, toZone).withCalendarIn(fromZone, toZone, nowMs)
            if (moved != plan) trouble.guard { store.upsert(moved) }
        }
        rearm(nowMs, trouble)
    }

    private fun TriggerDefinition.withWindowIn(from: String, to: ZoneId): TriggerDefinition =
        if (executionWindowZone != from || isOffPeak(from, executionWindows)) this
        else copy(executionWindowZone = to.id)

    private fun TriggerDefinition.withCalendarIn(from: String, to: ZoneId, nowMs: Long): TriggerDefinition {
        if (!enabled || calendarTime == null || calendarZone != from) return this
        val usual = dueAfter(nowMs) ?: return this
        val moved = copy(calendarZone = to.id)
        val next = moved.dueAfter(nowMs) ?: return this
        // A run that is due is not dropped, and neither is a start that somebody chose.
        val chosen = Instant.ofEpochMilli(nextAtMs).atZone(ZoneId.of(from)).toLocalDateTime().atZone(to).toInstant().toEpochMilli()
            .takeIf { nextAtMs > nowMs && nextAtMs != usual && it > nowMs }
        return moved.copy(nextAtMs = if (nextAtMs <= nowMs) nextAtMs else chosen ?: next)
    }

    /** One plan that fails must not stop the others. The first failure is thrown when the alarm is set. */
    private class Trouble {
        var first: Exception? = null
            private set

        fun guard(step: () -> Unit) {
            try { step() } catch (e: Exception) { first?.addSuppressed(e) ?: run { first = e } }
        }
    }
}
