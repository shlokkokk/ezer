package com.shlok.ezer.core.engine.trigger

import com.shlok.ezer.core.trigger.CONDITION_PLAN_EDITED
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerSnapshot
import com.shlok.ezer.core.trigger.TriggerStore
import com.shlok.ezer.core.trigger.TriggerWindow
import com.shlok.ezer.core.trigger.TriggerWindowState

/**
 * All plans and the ledger of their runs, in memory. Every function is one step for all threads and may be called again from inside a
 * callback. Results tell exactly whether something changed, because the host saves only then.
 */
class PlanBook(initial: TriggerSnapshot = TriggerSnapshot(emptyList(), emptyList())) : TriggerStore {
    private val plans = LinkedHashMap<String, TriggerDefinition>().apply { initial.triggers.forEach { put(it.id, it) } }
    private val slots = LinkedHashMap<String, TriggerWindow>().apply { initial.windows.forEach { put(it.key, it) } }

    @Synchronized fun snapshot(): TriggerSnapshot = TriggerSnapshot(all(), windows())
    @Synchronized override fun get(id: String): TriggerDefinition? = plans[id]
    @Synchronized override fun all(): List<TriggerDefinition> = plans.values.toList()
    @Synchronized override fun windows(): List<TriggerWindow> = slots.values.toList()

    @Synchronized override fun upsert(trigger: TriggerDefinition) {
        plans[trigger.id] = trigger.copy(
            // The one message a plan was made from is no address for later answers.
            channelPeer = trigger.channelPeer?.withoutReplyReference(),
            sendsAllowed = trigger.sendsAllowed && trigger.people.isNotEmpty() && trigger.reminderText == null,
        )
    }

    /** False when the plan is gone. [original] is the plan as the editor saw it, see [PlanMerge]. */
    @Synchronized fun edit(trigger: TriggerDefinition, original: TriggerDefinition? = null): Boolean {
        val stored = plans[trigger.id] ?: return false
        upsert(PlanMerge(stored, trigger, original, windows()).result())
        if (stored.conditionGoal != null) slots.values.filter { it.triggerId == stored.id && it.state.isCheck }
            .forEach { mark(it.key, TriggerWindowState.Skipped, CONDITION_PLAN_EDITED) }
        return true
    }

    @Synchronized override fun remove(id: String) {
        plans.remove(id)
        slots.values.removeAll { it.triggerId == id }
    }

    /** Writes the slot and the next time of a plan in one step, before anybody may act on it. */
    @Synchronized override fun claimDue(nowMs: Long, eligible: (TriggerDefinition) -> Boolean): List<TriggerWindow> {
        val ledger = windows()
        return all().filter { it.enabled && it.nextAtMs <= nowMs && !ledger.activeIn(it.id) && !it.slotTaken(ledger) && eligible(it) }.mapNotNull { plan ->
            val next = plan.dueAfter(nowMs)
            if (plan.repeats && next == null) return@mapNotNull null
            plans[plan.id] = if (next == null) plan.copy(enabled = false) else plan.copy(nextAtMs = next)
            add(TriggerWindow(plan.id, plan.nextAtMs, nowMs, plan.intervalMs?.let { (nowMs - plan.nextAtMs) / it } ?: 0))
        }
    }

    /** A run by hand. It leaves the next time alone; only when it meets exactly that moment, the two are one run. */
    @Synchronized override fun claimNow(id: String, nowMs: Long): TriggerWindow? {
        if (id !in plans || slots.values.activeIn(id)) return null
        return add(TriggerWindow(id, slots.values.freeFrom(id, nowMs), nowMs))
    }

    private fun add(slot: TriggerWindow): TriggerWindow = slot.also { slots[it.key] = it }

    @Synchronized override fun mark(key: String, state: TriggerWindowState, reason: String?): Boolean {
        val slot = slots[key] ?: return false
        if (slot.state.isFinal) return false
        slots[key] = slot.copy(state = state, reason = reason)
        if (!state.isActive) forgetOldRuns(slot.triggerId)
        return true
    }

    private fun forgetOldRuns(id: String) {
        val current = plans[id]?.nextAtMs
        slots.values.filter { it.triggerId == id && !it.state.isActive }.sortedByDescending { it.dueAtMs }.drop(RUNS_KEPT)
            // Without its slot a one-time plan that ran could run again.
            .filter { it.dueAtMs != current }.forEach { slots.remove(it.key) }
    }

    @Synchronized override fun retireDeliveredOneShots() {
        all().filter { !it.repeats && slots.values.at(it.id, it.nextAtMs)?.state == TriggerWindowState.Delivered }.forEach { remove(it.id) }
    }

    /**
     * The clock was wrong and far ahead, and is right again. Repeating plans that ran in that time forget those runs and come back to now.
     */
    @Synchronized override fun undoFutureRuns(nowMs: Long): Boolean {
        var changed = false
        slots.values.filter { it.claimedAtMs - CLOCK_TOLERANCE_MS > nowMs }.groupBy { it.triggerId }.forEach { (id, runs) ->
            val plan = plans[id]?.takeIf { it.repeats && !slots.values.activeIn(id) } ?: return@forEach
            val next = (plan.intervalMs?.let { plusOrMax(nowMs, 1, it) } ?: plan.dueAfter(nowMs)) ?: return@forEach
            runs.forEach { slots.remove(it.key) }
            plans[id] = plan.copy(nextAtMs = minOf(plan.nextAtMs, next), lastFiredAtMs = plan.lastFiredAtMs?.coerceAtMost(nowMs),
                baselineAtMs = plan.baselineAtMs?.coerceAtMost(nowMs))
            changed = true
        }
        return changed
    }

    private companion object {
        const val RUNS_KEPT = 100
        const val CLOCK_TOLERANCE_MS = 10 * 60_000L
    }
}
