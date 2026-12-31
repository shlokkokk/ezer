package com.shlok.ezer.core.trigger

import com.shlok.ezer.core.person.Person
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Serializable
enum class TriggerSource { User, Model, External }

@Serializable
data class TriggerDefinition(
    val id: String,
    val threadId: String,
    val goal: String,
    val nextAtMs: Long,
    
    val intervalMs: Long? = null,
    
    val conditionGoal: String? = null,
    val enabled: Boolean = true,
    
    val idleOnly: Boolean = false,
    
    val lastConditionMet: Boolean? = null,
    
    val reminderText: String? = null,
    
    val calendarTime: String? = null,
    val calendarZone: String? = null,
    val calendarDays: List<Int> = emptyList(),
    
    val notifyWhen: ConditionNotify = ConditionNotify.BecomesMet,
    
    val cooldownMs: Long? = null,
    
    val lastValue: String? = null,
    
    val baselineValue: String? = null,
    val baselineAtMs: Long? = null,
    
    val lastFiredAtMs: Long? = null,
    
    val calendarTimes: List<String> = emptyList(),
    
    val source: TriggerSource = TriggerSource.Model,
    
    val preauthorizedCallNumber: String? = null,
    
    val executionWindowZone: String? = null,
    val executionWindows: List<ExecutionWindow> = emptyList(),
    
    val miniappId: String? = null,
    
    val miniappFeed: String? = null,
    
    val channelPeer: com.shlok.ezer.core.run.ChannelPeer? = null,

    /** Whom the plan writes to or calls, settled when it was made. */
    val people: List<Person> = emptyList(),

    /** Names that fit nobody or several people, and nobody has chosen yet. */
    val openPeople: List<String> = emptyList(),

    /** The user allowed the messages to [people] once and for all, so [com.shlok.ezer.core.action.ApprovalMode.Ask] lets them through. */
    val sendsAllowed: Boolean = false,
) {
    init {
        require(id.isNotBlank() && threadId.isNotBlank() && goal.isNotBlank())
        require(nextAtMs >= 0 && (intervalMs == null || intervalMs > 0))
        require(calendarTime == null || (intervalMs == null && calendarZone != null && calendarDays.all { it in 1..7 }))
        require(cooldownMs == null || cooldownMs > 0)
        require(calendarTimes.isEmpty() || (calendarTime == calendarTimes.first() &&
            calendarTimes == normalizedCalendarTimes(calendarTimes)))
        require(executionWindows.isEmpty() || (executionWindowZone != null &&
            runCatching { ZoneId.of(executionWindowZone) }.isSuccess && executionWindows.all(::isValidExecutionWindow)))
        require(executionWindows.isNotEmpty() || executionWindowZone == null)
    }

    fun calendarClocks(): List<String> = calendarTimes.ifEmpty { listOfNotNull(calendarTime) }

    internal val isOnce: Boolean get() = intervalMs == null && calendarTime == null

    
    fun executionAtOrAfter(atMs: Long): Long =
        if (executionWindows.isEmpty() || reminderText != null) atMs
        else nextExecutionWindowAt(executionWindows, executionWindowZone!!, atMs)
}

/**
 * What this phone cannot read in the clocks of the plan, for example a zone that is missing in its older zone data.
 * Such a plan stays saved and is shown, but does not run by the clock and stops no other plan.
 */
fun TriggerDefinition.clockProblem(): PlanValidation? = when {
    calendarTime == null -> null
    runCatching { ZoneId.of(calendarZone) }.isFailure -> PlanValidation.InvalidZone
    runCatching { calendarClocks().map(LocalTime::parse) }.isFailure -> PlanValidation.InvalidClock
    else -> null
}

/** The next time of a repeating plan later than [afterMs], which is not before its own next time. An interval keeps its rhythm. */
internal fun TriggerDefinition.nextTimeAfter(afterMs: Long): Long {
    val every = intervalMs ?: return nextCalendarAt(calendarClocks(), calendarZone!!, calendarDays, afterMs)
    return nextAtMs + ((afterMs - nextAtMs) / every + 1) * every
}

internal fun TriggerDefinition.matchesCalendarRule(clocks: List<String>, zone: String, days: List<Int>): Boolean =
    calendarTime != null && calendarDays.distinct().sorted() == days && runCatching {
        ZoneId.of(calendarZone).id == zone && normalizedCalendarTimes(calendarClocks()) == clocks
    }.getOrDefault(false)

@Serializable
enum class TriggerWindowState { Claimed, Dispatched, ActionDispatched, Delivered, Skipped, Failed, Unknown }

@Serializable
data class TriggerWindow(
    val triggerId: String,
    val dueAtMs: Long,
    val claimedAtMs: Long,
    val missedIntervals: Long = 0,
    val state: TriggerWindowState = TriggerWindowState.Claimed,
    val reason: String? = null,
) {
    val key get() = "$triggerId:$dueAtMs"
}

fun failureStreakBefore(windows: List<TriggerWindow>, currentKey: String): Int {
    val current = windows.firstOrNull { it.key == currentKey } ?: return 0
    var streak = 0
    for (w in windows.filter { it.triggerId == current.triggerId && it.dueAtMs < current.dueAtMs }.sortedByDescending { it.dueAtMs }) {
        when (w.state) {
            TriggerWindowState.Failed -> streak++
            TriggerWindowState.Delivered, TriggerWindowState.Unknown -> return streak
            else -> Unit
        }
    }
    return streak
}

/** Smaller corrections are normal clock adjustments, and undoing a run for those would run the plan twice. */
private const val CLOCK_BACK_MS = 10 * 60_000L

interface TriggerStore {
    fun upsert(trigger: TriggerDefinition)
    fun get(id: String): TriggerDefinition?
    fun all(): List<TriggerDefinition>
    fun windows(): List<TriggerWindow>
    fun claimDue(nowMs: Long, eligible: (TriggerDefinition) -> Boolean = { true }): List<TriggerWindow>
    
    fun claimNow(id: String, nowMs: Long): TriggerWindow?
    fun mark(key: String, state: TriggerWindowState, reason: String? = null): Boolean

    /**
     * Brings repeating plans back that ran while the clock was wrongly set ahead. Their next time was counted from
     * that wrong time, so without this they would wait until the real clock gets there.
     */
    fun undoFutureRuns(nowMs: Long): Boolean = false

    /**
     * Moves repeating plans on whose next time was used already, by a run started by hand at that moment or before a small
     * correction of the clock. The same slot never runs twice, so without this they would never run again.
     */
    fun leaveUsedSlots(nowMs: Long): Boolean = false
    
    fun retireDeliveredOneShots()
    fun remove(id: String)
}

@Serializable
data class TriggerSnapshot(val triggers: List<TriggerDefinition>, val windows: List<TriggerWindow>) {
    fun recentWindows(triggerId: String, limit: Int): List<TriggerWindow> = windows.asSequence()
        .filter { it.triggerId == triggerId }
        .sortedWith(compareByDescending<TriggerWindow> { it.claimedAtMs }.thenByDescending { it.dueAtMs })
        .take(limit)
        .toList()
}

class MemoryTriggerStore(initial: TriggerSnapshot = TriggerSnapshot(emptyList(), emptyList())) : TriggerStore {
    private val triggers = linkedMapOf<String, TriggerDefinition>()
    private val ledger = linkedMapOf<String, TriggerWindow>()

    init {
        initial.triggers.forEach { triggers[it.id] = it }
        initial.windows.forEach { ledger[it.key] = it }
    }

    @Synchronized fun snapshot() = TriggerSnapshot(triggers.values.toList(), ledger.values.toList())

    @Synchronized override fun upsert(trigger: TriggerDefinition) { triggers[trigger.id] = trigger.storable() }

    
    @Synchronized fun edit(trigger: TriggerDefinition, original: TriggerDefinition? = null): Boolean {
        val previous = triggers[trigger.id] ?: return false
        val updated = if (original != null) trigger.mergedInto(previous, original, windows()) else trigger
        // A one-time check that this edit cancels has no later turn. Nothing was done yet, so it is checked once more, in a slot of its own.
        val again = previous.isOnce && previous.conditionGoal != null && (trigger.enabled || original?.enabled == false) &&
            ledger["${previous.id}:${previous.nextAtMs}"]?.state.let { it == TriggerWindowState.Claimed || it == TriggerWindowState.Dispatched }
        if (previous.conditionGoal != null) {
            ledger.values.filter { it.triggerId == trigger.id &&
                (it.state == TriggerWindowState.Claimed || it.state == TriggerWindowState.Dispatched) }
                .forEach { mark(it.key, TriggerWindowState.Skipped, CONDITION_PLAN_EDITED) }
        }
        triggers[trigger.id] = updated.storable().withConditionHistoryFrom(previous).let {
            if (!again) it else it.copy(enabled = true, nextAtMs = if (it.isOnce) freeSlot(it.id, it.nextAtMs) else it.nextAtMs)
        }
        return true
    }

    private fun freeSlot(id: String, fromMs: Long): Long = generateSequence(fromMs) { it + 1 }.first { "$id:$it" !in ledger }

    @Synchronized override fun remove(id: String) {
        triggers.remove(id)
        ledger.entries.removeAll { it.value.triggerId == id }
    }
    @Synchronized override fun get(id: String) = triggers[id]
    @Synchronized override fun all() = triggers.values.toList()
    @Synchronized override fun windows() = ledger.values.toList()

    @Synchronized override fun claimDue(nowMs: Long, eligible: (TriggerDefinition) -> Boolean): List<TriggerWindow> {
        val active = ledger.values.filter { it.state == TriggerWindowState.Claimed ||
            it.state == TriggerWindowState.Dispatched || it.state == TriggerWindowState.ActionDispatched }
            .map { it.triggerId }.toSet()
        val due = triggers.values.filter { it.enabled && it.id !in active && it.nextAtMs <= nowMs &&
            ledger["${it.id}:${it.nextAtMs}"] == null && it.clockProblem() == null && eligible(it) }
        return due.map { t ->
            val interval = t.intervalMs
            val missed = if (interval == null) 0 else (nowMs - t.nextAtMs) / interval
            val window = TriggerWindow(t.id, t.nextAtMs, nowMs, missed)
            ledger[window.key] = window
            triggers[t.id] = when {
                t.calendarTime != null -> t.copy(nextAtMs = nextCalendarAt(t.calendarClocks(), t.calendarZone!!,
                    t.calendarDays, nowMs))
                interval != null -> t.copy(nextAtMs = t.nextAtMs + (missed + 1) * interval)
                else -> t.copy(enabled = false)
            }
            window
        }
    }

    @Synchronized override fun claimNow(id: String, nowMs: Long): TriggerWindow? {
        if (triggers[id] == null || ledger.values.any { it.triggerId == id && it.state in setOf(
                TriggerWindowState.Claimed, TriggerWindowState.Dispatched, TriggerWindowState.ActionDispatched) }) return null
        return TriggerWindow(id, freeSlot(id, nowMs), nowMs).also { ledger[it.key] = it }
    }

    @Synchronized override fun mark(key: String, state: TriggerWindowState, reason: String?): Boolean {
        val old = ledger[key] ?: return false
        if (old.state == TriggerWindowState.Delivered || old.state == TriggerWindowState.Skipped || old.state == TriggerWindowState.Failed) return false
        ledger[key] = old.copy(state = state, reason = reason)
        if (state == TriggerWindowState.Delivered || state == TriggerWindowState.Skipped ||
            state == TriggerWindowState.Failed || state == TriggerWindowState.Unknown)
            pruneCompleted(old.triggerId)
        return true
    }

    private fun pruneCompleted(id: String) {
        ledger.values.filter { it.triggerId == id && it.state in setOf(
            TriggerWindowState.Delivered, TriggerWindowState.Skipped, TriggerWindowState.Failed,
            TriggerWindowState.Unknown) }
            .sortedByDescending { it.dueAtMs }.drop(100).forEach { ledger.remove(it.key) }
    }

    @Synchronized override fun undoFutureRuns(nowMs: Long): Boolean {
        var changed = false
        for (t in triggers.values.toList()) {
            if (t.isOnce || t.clockProblem() != null) continue
            val windows = ledger.values.filter { it.triggerId == t.id }
            if (windows.any { it.state == TriggerWindowState.Claimed || it.state == TriggerWindowState.Dispatched ||
                    it.state == TriggerWindowState.ActionDispatched }) continue
            val ahead = windows.filter { it.claimedAtMs - nowMs > CLOCK_BACK_MS }
            if (ahead.isEmpty()) continue
            ahead.forEach { ledger.remove(it.key) }
            val next = if (t.calendarTime != null) nextCalendarAt(t.calendarClocks(), t.calendarZone!!, t.calendarDays, nowMs)
                else nowMs + t.intervalMs!!
            triggers[t.id] = t.copy(
                nextAtMs = minOf(t.nextAtMs, next),
                lastFiredAtMs = t.lastFiredAtMs?.coerceAtMost(nowMs),
                baselineAtMs = t.baselineAtMs?.coerceAtMost(nowMs),
            )
            changed = true
        }
        return changed
    }

    @Synchronized override fun leaveUsedSlots(nowMs: Long): Boolean {
        val used = triggers.values.filter { t -> !t.isOnce && "${t.id}:${t.nextAtMs}" in ledger && t.clockProblem() == null &&
            ledger.values.none { it.triggerId == t.id && it.state in setOf(
                TriggerWindowState.Claimed, TriggerWindowState.Dispatched, TriggerWindowState.ActionDispatched) } }
        used.forEach { t ->
            val next = generateSequence(t.nextTimeAfter(maxOf(nowMs, t.nextAtMs)), t::nextTimeAfter).first { "${t.id}:$it" !in ledger }
            triggers[t.id] = t.copy(nextAtMs = next)
        }
        return used.isNotEmpty()
    }

    @Synchronized override fun retireDeliveredOneShots() {
        val retired = triggers.values.filter { it.isOnce && ledger.values.any { w ->
            w.triggerId == it.id && w.dueAtMs == it.nextAtMs && w.state == TriggerWindowState.Delivered } }
            .map { it.id }
        retired.forEach { id -> triggers.remove(id); ledger.entries.removeAll { it.value.triggerId == id } }
    }
}

fun TriggerDefinition.slotTaken(windows: List<TriggerWindow>): Boolean =
    windows.any { it.triggerId == id && it.dueAtMs == nextAtMs }

fun TriggerDefinition.canToggle(windows: List<TriggerWindow>): Boolean =
    enabled || (!slotTaken(windows) && clockProblem() == null)

fun nextCalendarAt(time: String, zone: String, days: List<Int>, afterMs: Long): Long =
    nextCalendarAt(listOf(time), zone, days, afterMs)

fun nextCalendarAt(times: List<String>, zone: String, days: List<Int>, afterMs: Long): Long {
    require(times.isNotEmpty())
    val localTimes = times.map(LocalTime::parse)
    val zoneId = ZoneId.of(zone)
    var date = Instant.ofEpochMilli(afterMs).atZone(zoneId).toLocalDate()
    repeat(9) {
        if (days.isEmpty() || date.dayOfWeek.value in days) {
            val candidate = localTimes.map { date.atTime(it).atZone(zoneId).toInstant().toEpochMilli() }
                .filter { it > afterMs }.minOrNull()
            if (candidate != null) return candidate
        }
        date = date.plusDays(1)
    }
    error("calendar schedule has no matching day")
}

private val CALENDAR_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

fun normalizedCalendarTimes(times: List<String>): List<String> {
    require(times.isNotEmpty())
    return times.map { raw ->
        val time = LocalTime.parse(raw.trim())
        require(time.second == 0 && time.nano == 0)
        CALENDAR_CLOCK.format(time)
    }.distinct().sorted()
}

/** Times that passed while a repeating plan was off are not made up for: it goes on with its next one. */
private fun TriggerDefinition.switchedOn(nowMs: Long): TriggerDefinition =
    copy(enabled = true, nextAtMs = if (nextAtMs > nowMs || isOnce) nextAtMs else nextTimeAfter(nowMs))

/** In a new zone the clocks stay. A run that is due stays due, and a start planned for a later day keeps its date. */
private fun TriggerDefinition.nextInZone(nowMs: Long, zone: ZoneId): Long {
    if (nextAtMs <= nowMs) return nextAtMs
    val later = nextAtMs > nextTimeAfter(nowMs)
    val moved = Instant.ofEpochMilli(nextAtMs).atZone(ZoneId.of(calendarZone)).toLocalDateTime().atZone(zone).toInstant().toEpochMilli()
    return if (later && moved > nowMs) moved else nextCalendarAt(calendarClocks(), zone.id, calendarDays, nowMs)
}

fun TriggerDefinition.rescheduledTo(nextAtMs: Long, windows: List<TriggerWindow>): TriggerDefinition {
    val local = calendarZone?.let { zone ->
        CALENDAR_CLOCK.format(Instant.ofEpochMilli(nextAtMs).atZone(ZoneId.of(zone)))
    }
    val clocks = calendarClocks()
    val minute = this.nextAtMs - Math.floorMod(this.nextAtMs, 60_000L)
    val moved = calendarZone?.let { zone ->
        val zoneId = ZoneId.of(zone)
        val day = Instant.ofEpochMilli(minute).atZone(zoneId).toLocalDate()
        clocks.firstOrNull { day.atTime(LocalTime.parse(it)).atZone(zoneId).toInstant().toEpochMilli() == minute }
    } ?: clocks.singleOrNull()
    val times = if (calendarTime == null) emptyList()
        else normalizedCalendarTimes(listOfNotNull(local) + (clocks - setOfNotNull(moved)))
    return copy(nextAtMs = nextAtMs, enabled = enabled || slotTaken(windows), calendarTime = times.firstOrNull(), calendarTimes = times)
}

fun TriggerDefinition.reopenedIfRanAndMoved(original: TriggerDefinition, windows: List<TriggerWindow>): TriggerDefinition =
    if (!enabled && nextAtMs != original.nextAtMs && original.slotTaken(windows)) copy(enabled = true) else this

fun upcoming(def: TriggerDefinition, afterMs: Long, count: Int): List<Long> {
    if (count <= 0 || def.clockProblem() != null) return emptyList()
    val out = ArrayList<Long>(count)
    val constrained = def.executionWindows.isNotEmpty() && def.reminderText == null
    when {
        def.calendarTime != null -> {
            var at = if (!constrained && def.nextAtMs < afterMs)
                nextCalendarAt(def.calendarClocks(), def.calendarZone!!, def.calendarDays, afterMs)
            else def.nextAtMs
            repeat(count) {
                val earliest = if (out.isEmpty()) maxOf(at, afterMs) else at
                val runAt = def.executionAtOrAfter(earliest)
                out += runAt
                at = nextCalendarAt(def.calendarClocks(), def.calendarZone!!, def.calendarDays, runAt)
            }
        }
        def.intervalMs != null && def.intervalMs > 0 -> {
            val interval = def.intervalMs
            var scheduled = def.nextAtMs
            if (!constrained && scheduled < afterMs) scheduled += ((afterMs - scheduled - 1) / interval + 1) * interval
            repeat(count) {
                val earliest = if (out.isEmpty()) maxOf(scheduled, afterMs) else scheduled
                val runAt = def.executionAtOrAfter(earliest)
                out += runAt
                scheduled += ((runAt - scheduled) / interval + 1) * interval
            }
        }
        else -> out += def.executionAtOrAfter(if (constrained) maxOf(def.nextAtMs, afterMs) else def.nextAtMs)
    }
    return out
}

class TriggerEngine(private val store: TriggerStore, private val scheduleAlarm: (Long?) -> Unit,
    private val isIdle: () -> Boolean = { true }, private val idleRetryMs: Long = 60_000L,
    private val dispatch: (TriggerDefinition, TriggerWindow) -> Unit) {
    fun rearm(nowMs: Long) {
        store.windows().filter { it.state == TriggerWindowState.Claimed }
            .forEach { store.mark(it.key, TriggerWindowState.Unknown, "process restarted before dispatch confirmation") }
        store.leaveUsedSlots(nowMs)
        val idle = isIdle()
        val windows = store.windows()
        val active = windows.filter { it.state == TriggerWindowState.Claimed ||
            it.state == TriggerWindowState.Dispatched || it.state == TriggerWindowState.ActionDispatched }
            .map { it.triggerId }.toSet()
        scheduleAlarm(store.all().filter { it.enabled && (it.id in active || (!it.slotTaken(windows) && it.clockProblem() == null)) }.minOfOrNull {
            if (it.id in active) nowMs + idleRetryMs
            else {
                val earliest = maxOf(if (it.idleOnly && !idle) nowMs + idleRetryMs else nowMs, it.nextAtMs)
                it.executionAtOrAfter(earliest)
            }
        })
    }

    
    fun setEnabled(id: String, enabled: Boolean, nowMs: Long): Boolean {
        if (enabled) store.leaveUsedSlots(nowMs)
        val trigger = store.get(id) ?: return false
        if (enabled && (trigger.slotTaken(store.windows()) || trigger.clockProblem() != null)) return false
        if (!enabled && trigger.conditionGoal != null) {
            store.windows().filter { it.triggerId == id &&
                (it.state == TriggerWindowState.Claimed || it.state == TriggerWindowState.Dispatched) }
                .forEach { store.mark(it.key, TriggerWindowState.Skipped, CONDITION_PLAN_DISABLED) }
        }
        store.upsert(if (enabled && !trigger.enabled) trigger.switchedOn(nowMs) else trigger.copy(enabled = enabled))
        rearm(nowMs)
        return true
    }

    
    fun rezone(nowMs: Long, fromZone: String, toZone: ZoneId) {
        if (fromZone == toZone.id) return
        store.all().filter { (it.enabled && it.calendarTime != null && it.calendarZone == fromZone && it.clockProblem() == null) ||
            it.executionWindowZone == fromZone }
            .forEach { t ->
                val moveCalendar = t.enabled && t.calendarTime != null && t.calendarZone == fromZone && t.clockProblem() == null
                val moveExecution = t.executionWindowZone == fromZone &&
                    !(t.executionWindowZone == DEEPSEEK_OFF_PEAK_ZONE && t.executionWindows == DEEPSEEK_OFF_PEAK_WINDOWS)
                store.upsert(
                    t.copy(
                        calendarZone = if (moveCalendar) toZone.id else t.calendarZone,
                        nextAtMs = if (moveCalendar) t.nextInZone(nowMs, toZone) else t.nextAtMs,
                        executionWindowZone = if (moveExecution) toZone.id else t.executionWindowZone,
                    )
                )
            }
        rearm(nowMs)
    }

    fun fire(nowMs: Long) {
        val idle = isIdle()
        store.claimDue(nowMs) { (!it.idleOnly || idle) && it.executionAtOrAfter(nowMs) == nowMs }.forEach { window ->
            val trigger = store.get(window.triggerId) ?: return@forEach
            try {
                dispatch(trigger, window)
                store.mark(window.key, TriggerWindowState.Dispatched)
            } catch (e: Exception) {
                store.mark(window.key, TriggerWindowState.Unknown, e::class.simpleName)
            }
        }
        rearm(nowMs)
    }
}

private fun TriggerDefinition.storable(): TriggerDefinition =
    if (channelPeer?.replyReference == null) this else copy(channelPeer = channelPeer.withoutReplyReference())
