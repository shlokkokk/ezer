package com.shlok.ezer.core.engine.proactive

import java.time.ZoneId

/** How a notification was judged, for the post it was judged at. A newer post of the same notification is open again. */
sealed interface TriageMark {
    val postedAtMs: Long

    data class Done(override val postedAtMs: Long, val verdict: TriageVerdict) : TriageMark
    data class Failed(override val postedAtMs: Long) : TriageMark
}

/** What to do next. */
sealed interface TriagePlan {
    data class Send(val packageName: String) : TriagePlan
    data class WaitUntil(val atMs: Long) : TriagePlan
    data class Idle(val why: Why) : TriagePlan

    enum class Why { Locked, Nothing, BudgetUsedUp, Busy, InFlight }
}

data class PendingApp(val firstAtMs: Long, val count: Int)

data class TriageCounts(val pending: Int = 0, val judged: Int = 0, val failed: Int = 0, val sending: Int = 0, val cooling: Int = 0)

/**
 * Decides when which notifications are judged. Those of one app are gathered for a moment and go together. A notification that keeps changing
 * is judged less and less often, so that a chatty app does not use up the day. Not safe for several threads; the caller keeps it on one.
 */
class TriagePlanner(
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val windowMs: Long = WINDOW_MS,
    private val batchMax: Int = NoticeTriage.MAX_BATCH,
    private val surfaceCap: Int = SURFACE_CAP_PER_APP,
) {
    /** A notification that was judged, or failed, rests [untilMs]. [newerAtMs]: when a newer post of it was first noticed. */
    private data class Rest(val untilMs: Long, val verdicts: Int, val newerAtMs: Long? = null, val failures: Int = 0)

    /** The posts that are with the model now. */
    private class Batch(val packageName: String, val posts: Map<String, Long>)

    private var records = emptyList<NoticeRecord>()
    private var history = emptyMap<String, List<NoticeLine>>()
    private var nowMs = Long.MIN_VALUE
    private val marks = HashMap<String, TriageMark>()
    private val rests = HashMap<String, Rest>()

    /** When the gathering of an app began. */
    private val firstAt = HashMap<String, Long>()
    private var batch: Batch? = null

    /** The notifications of today the user was told about, by app. Changing one of them again does not count again. */
    private val surfaced = HashMap<String, MutableSet<String>>()
    private var surfacedDay = Long.MIN_VALUE
    private var budgetOutDay: Long? = null

    val inFlightNow: Boolean get() = batch != null
    val inFlightApp: String? get() = batch?.packageName

    /** Takes over what is on the screen now. */
    fun sync(snapshot: NoticeInbox.Snapshot, nowMs: Long) {
        records = snapshot.records
        history = snapshot.history
        val here = records.mapTo(HashSet(), NoticeRecord::key)
        marks.keys.retainAll(here)
        rests.keys.retainAll(here)
        batch = batch?.let { b -> Batch(b.packageName, b.posts.filterKeys(here::contains)) }
        for (r in records) if (open(r)) rests.computeIfPresent(r.key) { _, rest -> if (rest.newerAtMs == null) rest.copy(newerAtMs = nowMs) else rest }
        moveTo(nowMs)
    }

    fun mark(record: NoticeRecord): TriageMark? = marks[record.key]?.takeIf { it.postedAtMs == record.postedAtMs }

    fun marks(): Map<String, TriageMark> = marks.toMap()

    /** Neither judged nor with the model. */
    private fun open(r: NoticeRecord): Boolean = mark(r) == null && batch?.posts?.get(r.key) != r.postedAtMs

    private fun resting(r: NoticeRecord): Boolean = (rests[r.key] ?: return false).untilMs > nowMs

    fun pending(): List<NoticeRecord> = records.filter { open(it) && !resting(it) }

    fun cooling(): List<NoticeRecord> = records.filter { open(it) && resting(it) }

    fun pendingApps(): Map<String, PendingApp> = pending().groupingBy(NoticeRecord::packageName).eachCount()
        .mapValues { (app, count) -> PendingApp(firstAt[app] ?: Long.MAX_VALUE, count) }

    fun counts(): TriageCounts {
        val now = records.mapNotNull(::mark)
        val (failedBefore, resting) = cooling().partition { marks[it.key] is TriageMark.Failed }
        return TriageCounts(
            pending = pending().size,
            judged = now.count { it is TriageMark.Done },
            failed = now.count { it is TriageMark.Failed } + failedBefore.size,
            sending = batch?.posts?.size ?: 0,
            cooling = resting.size,
        )
    }

    fun plan(unlocked: Boolean, busy: Boolean, budgetLeft: Boolean, nowMs: Long): TriagePlan {
        moveTo(nowMs)
        if (unlocked && batch != null) return TriagePlan.Idle(TriagePlan.Why.InFlight)
        val wakeAt = cooling().minOfOrNull { rests.getValue(it.key).untilMs }
        return decide(unlocked, busy, budgetLeft && !budgetLatched(nowMs), pendingApps(), nowMs, windowMs, batchMax, wakeAt)
    }

    /** Hands out the next batch of an app, the oldest first. It ends with [finish], [fail], [abort] or [budgetExhausted]. */
    fun begin(packageName: String): List<TriageItem> {
        check(batch == null) { "one batch at a time" }
        val picked = pending().filter { it.packageName == packageName }.sortedBy(NoticeRecord::postedAtMs).take(batchMax)
        if (picked.isEmpty()) return emptyList()
        batch = Batch(packageName, picked.associate { it.key to it.postedAtMs })
        for (r in picked) rests.computeIfPresent(r.key) { _, rest -> rest.copy(newerAtMs = null) }
        return picked.map { TriageItem(it, history[it.key].orEmpty()) }
    }

    /** Ends the batch and goes through what is still on the screen of it. [each] is told whether there is a newer post by now. */
    private inline fun end(each: (key: String, posted: Long, newer: Boolean, app: String) -> Unit) {
        val done = batch ?: return
        batch = null
        val here = records.associateBy(NoticeRecord::key)
        for ((key, posted) in done.posts) each(key, posted, (here[key] ?: continue).postedAtMs != posted, done.packageName)
    }

    fun finish(verdicts: Map<String, TriageVerdict>, nowMs: Long) = end { key, posted, newer, app ->
        val said = verdicts[key] ?: TriageVerdict(TriageDecision.Ignore, note = TriageNote.NoVerdict)
        val verdict = if (said.decision == TriageDecision.Surface && !maySurface(app, key, nowMs)) {
            TriageVerdict(TriageDecision.Ignore, note = TriageNote.SurfaceCapped)
        } else {
            said
        }
        marks[key] = TriageMark.Done(posted, verdict)
        val times = (rests[key]?.verdicts ?: 0) + 1
        // The user was told about the old post. The newer one may matter as well, so it does not wait as long.
        val rest = cooldownMs(if (newer) TriageDecision.Ignore else verdict.decision, times)
        rests[key] = Rest(nowMs + rest, times, newerAtMs = if (newer) nowMs else null)
    }

    private fun maySurface(app: String, key: String, nowMs: Long): Boolean {
        val today = TopicPool.dayOf(nowMs, zone())
        if (today != surfacedDay) surfaced.clear()
        surfacedDay = today
        val told = surfaced.getOrPut(app, ::HashSet)
        val id = NoticeDedup.idOf(key)
        return id in told || (told.size < surfaceCap && told.add(id))
    }

    fun fail(nowMs: Long) = end { key, posted, newer, _ ->
        marks[key] = TriageMark.Failed(posted)
        val before = rests[key]
        val failures = (before?.failures ?: 0) + 1
        rests[key] = Rest(nowMs + failureHoldMs(failures), before?.verdicts ?: 0, if (newer) nowMs else null, failures)
    }

    /** The batch was not sent after all. */
    fun abort() {
        batch = null
    }

    /** The limit of the day is used up: nothing more until tomorrow, or until [clearBudgetLatch]. */
    fun budgetExhausted(nowMs: Long) {
        abort()
        budgetOutDay = TopicPool.dayOf(nowMs, zone())
    }

    fun clearBudgetLatch() {
        budgetOutDay = null
    }

    fun budgetLatched(nowMs: Long): Boolean = budgetOutDay == TopicPool.dayOf(nowMs, zone())

    /** The user asks for another try. It starts at once. */
    fun retryFailed(nowMs: Long): Int {
        val failed = records.filter { marks[it.key] is TriageMark.Failed }
        for (r in failed) {
            marks -= r.key
            rests.computeIfPresent(r.key) { _, rest -> rest.copy(untilMs = minOf(rest.untilMs, nowMs)) }
            firstAt.merge(r.packageName, nowMs - windowMs, ::minOf)
        }
        return failed.size
    }

    /** Forgets everything but how often the user was told something today. */
    fun clear() {
        abort()
        marks.clear()
        rests.clear()
        firstAt.clear()
        records = emptyList()
        history = emptyMap()
    }

    /** Sets the time and starts the gathering for apps that have something open now. */
    private fun moveTo(nowMs: Long) {
        this.nowMs = nowMs
        val open = pending()
        val app = inFlightApp
        firstAt.keys.retainAll(open.map(NoticeRecord::packageName) + listOfNotNull(app))
        for (r in open) {
            // A rested one was ready as soon as its rest was over and something new had come.
            val since = rests[r.key]?.let { maxOf(it.untilMs, it.newerAtMs ?: nowMs) } ?: nowMs
            firstAt.merge(r.packageName, since, ::minOf)
        }
        if (app != null) firstAt.putIfAbsent(app, nowMs)
    }

    companion object {
        const val WINDOW_MS = 20_000L
        const val SURFACE_CAP_PER_APP = 20
        private const val MINUTE_MS = 60_000L
        const val SURFACE_COOLDOWN_MS = 30 * MINUTE_MS
        val BACKOFF_MS: List<Long> = listOf(2, 5, 15, 30).map { it * MINUTE_MS }

        private fun step(times: Int): Long = BACKOFF_MS[(times - 1).coerceIn(BACKOFF_MS.indices)]

        /** How long a notification rests after it was judged for the [verdicts]th time. */
        fun cooldownMs(decision: TriageDecision, verdicts: Int): Long =
            if (decision == TriageDecision.Surface) SURFACE_COOLDOWN_MS else step(verdicts)

        fun failureHoldMs(failures: Int): Long = step(failures)

        /** [coolingUntilMs]: when the first resting notification is ready again. */
        fun decide(
            unlocked: Boolean, busy: Boolean, budgetLeft: Boolean, pending: Map<String, PendingApp>, nowMs: Long,
            windowMs: Long = WINDOW_MS, batchMax: Int = NoticeTriage.MAX_BATCH, coolingUntilMs: Long? = null,
        ): TriagePlan {
            val why = when {
                !unlocked -> TriagePlan.Why.Locked
                pending.isEmpty() && coolingUntilMs == null -> TriagePlan.Why.Nothing
                !budgetLeft -> TriagePlan.Why.BudgetUsedUp
                busy -> TriagePlan.Why.Busy
                else -> null
            }
            if (why != null) return TriagePlan.Idle(why)
            val (app, _) = pending.filterValues { it.count >= batchMax || nowMs - it.firstAtMs >= windowMs }
                .minByOrNull { it.value.firstAtMs } ?: return TriagePlan.WaitUntil(
                (pending.values.map { it.firstAtMs + windowMs } + listOfNotNull(coolingUntilMs)).min(),
            )
            return TriagePlan.Send(app)
        }
    }
}
