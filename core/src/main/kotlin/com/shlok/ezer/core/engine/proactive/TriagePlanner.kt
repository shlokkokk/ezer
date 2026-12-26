package com.shlok.ezer.core.engine.proactive

import java.time.Instant
import java.time.ZoneId

sealed interface TriageMark {
    val postedAtMs: Long

    data class Done(override val postedAtMs: Long, val verdict: TriageVerdict) : TriageMark
    data class Failed(override val postedAtMs: Long) : TriageMark
}

sealed interface TriagePlan {
    enum class Why { Locked, Nothing, BudgetUsedUp, Busy, InFlight }

    data class Send(val packageName: String) : TriagePlan
    data class WaitUntil(val atMs: Long) : TriagePlan
    data class Idle(val why: Why) : TriagePlan
}

data class PendingApp(val firstAtMs: Long, val count: Int)

data class TriageCounts(
    val pending: Int = 0,
    val judged: Int = 0,
    val failed: Int = 0,
    val sending: Int = 0,
    val cooling: Int = 0,
)

class TriagePlanner(
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val windowMs: Long = WINDOW_MS,
    private val batchMax: Int = NoticeTriage.MAX_BATCH,
    private val surfaceCap: Int = SURFACE_CAP_PER_APP,
) {
    private data class Cool(
        val untilMs: Long,
        val verdicts: Int = 0,
        val newerAtMs: Long? = null,
        val failures: Int = 0,
    )

    private var records: List<NoticeRecord> = emptyList()
    private var history: Map<String, List<NoticeLine>> = emptyMap()
    private val marksMap = LinkedHashMap<String, TriageMark>()
    private val cools = HashMap<String, Cool>()
    private val firstSeen = HashMap<String, Long>()
    private val surfaceKeysByApp = HashMap<String, MutableSet<String>>()
    private var surfaceDay: Long = Long.MIN_VALUE
    private var budgetDay: Long? = null
    private var inFlight: List<NoticeRecord>? = null
    private var inFlightPkg: String? = null
    private var nowRef: Long = 0L

    val inFlightNow: Boolean get() = inFlight != null
    val inFlightApp: String? get() = inFlightPkg

    fun sync(snapshot: NoticeInbox.Snapshot, nowMs: Long) {
        nowRef = nowMs
        rollover(nowMs)
        records = snapshot.records
        history = snapshot.history
        val liveKeys = records.mapTo(HashSet()) { it.key }
        marksMap.keys.retainAll(liveKeys)
        for (r in records) {
            val m = marksMap[r.key]
            if (m != null && m.postedAtMs != r.postedAtMs) {
                marksMap.remove(r.key)
            }
            val cool = cools[r.key]
            if (cool != null && nowMs >= cool.untilMs && marksMap[r.key] !is TriageMark.Done) {
                // Keep verdict/failure counters across cooldown expiry for backoff.
            }
            if (r.key !in marksMap) {
                firstSeen.putIfAbsent(r.key, nowMs)
            } else {
                firstSeen.remove(r.key)
            }
        }
        firstSeen.keys.retainAll(liveKeys)
        cools.keys.retainAll(liveKeys)
    }

    fun mark(record: NoticeRecord): TriageMark? =
        marksMap[record.key]?.takeIf { it.postedAtMs == record.postedAtMs }

    fun marks(): Map<String, TriageMark> = marksMap.toMap()

    fun pending(): List<NoticeRecord> {
        val sending = inFlight?.mapTo(HashSet()) { it.key } ?: emptySet()
        return records.filter { r ->
            r.key !in sending && mark(r) == null && !isCooling(r.key, nowRef)
        }
    }

    fun cooling(): List<NoticeRecord> = records.filter { r ->
        mark(r) == null && isCooling(r.key, nowRef)
    }

    fun pendingApps(): Map<String, PendingApp> {
        val grouped = pending().groupBy { it.packageName }
        val out = LinkedHashMap<String, PendingApp>()
        for ((pkg, list) in grouped) {
            val earliest = list.minOf { firstSeen[it.key] ?: it.postedAtMs }
            out[pkg] = PendingApp(earliest, list.size)
        }
        return out
    }

    fun counts(): TriageCounts {
        val sendingKeys = inFlight?.mapTo(HashSet()) { it.key } ?: emptySet()
        var pendingCount = 0
        var judgedCount = 0
        var failedCount = 0
        var sendingCount = 0
        var coolingCount = 0
        for (r in records) {
            when {
                r.key in sendingKeys -> sendingCount++
                mark(r) is TriageMark.Done -> judgedCount++
                mark(r) is TriageMark.Failed -> failedCount++
                isCooling(r.key, nowRef) -> coolingCount++
                else -> pendingCount++
            }
        }
        return TriageCounts(pendingCount, judgedCount, failedCount, sendingCount, coolingCount)
    }

    fun plan(locked: Boolean, busy: Boolean, budgetUsedUp: Boolean, nowMs: Long): TriagePlan {
        nowRef = nowMs
        rollover(nowMs)
        if (locked) return TriagePlan.Idle(TriagePlan.Why.Locked)
        if (inFlight != null) return TriagePlan.Idle(TriagePlan.Why.InFlight)
        val apps = pendingApps()
        val nextCool = cools.entries
            .filter { (key, cool) -> marksMap[key] !is TriageMark.Done && cool.untilMs > nowMs }
            .minOfOrNull { it.value.untilMs }
        val effectiveBudget = budgetUsedUp || budgetLatched(nowMs)
        return decide(!locked, busy, !effectiveBudget, apps, nowMs, windowMs, batchMax, nextCool)
    }

    fun begin(packageName: String): List<TriageItem> {
        val batch = pending()
            .filter { it.packageName == packageName }
            .sortedBy { firstSeen[it.key] ?: it.postedAtMs }
            .take(batchMax)
        inFlight = batch
        inFlightPkg = if (batch.isNotEmpty()) packageName else null
        return batch.map { r -> TriageItem(r, history[r.key].orEmpty()) }
    }

    fun finish(verdicts: Map<String, TriageVerdict>, nowMs: Long) {
        nowRef = nowMs
        rollover(nowMs)
        val batch = inFlight ?: return
        inFlight = null
        inFlightPkg = null
        val currentByKey = records.associateBy { it.key }
        batch.forEachIndexed { idx, sent ->
            val raw = verdicts[NoticeTriage.idOf(idx)] ?: TriageVerdict(TriageDecision.Ignore, "", TriageNote.NoVerdict)
            val updatedDuringFlight = currentByKey[sent.key]?.postedAtMs?.let { it != sent.postedAtMs } ?: false
            val finalVerdict = if (raw.decision == TriageDecision.Surface) {
                val appKeys = surfaceKeysByApp.getOrPut(sent.packageName) { HashSet() }
                val keyHash = NoticeDedup.idOf(sent.key)
                if (keyHash in appKeys || appKeys.size < surfaceCap) {
                    appKeys.add(keyHash)
                    raw
                } else {
                    TriageVerdict(TriageDecision.Ignore, raw.reason, TriageNote.SurfaceCapped)
                }
            } else {
                raw
            }
            val prevCool = cools[sent.key]
            val verdictCount = (prevCool?.verdicts ?: 0) + 1
            val coolDecision = if (updatedDuringFlight && finalVerdict.decision == TriageDecision.Surface) {
                TriageDecision.Ignore
            } else {
                finalVerdict.decision
            }
            val holdMs = cooldownMs(coolDecision, verdictCount)
            cools[sent.key] = Cool(untilMs = nowMs + holdMs, verdicts = verdictCount, newerAtMs = null, failures = 0)
            marksMap[sent.key] = TriageMark.Done(sent.postedAtMs, finalVerdict)
            firstSeen.remove(sent.key)
        }
    }

    fun fail(nowMs: Long) {
        nowRef = nowMs
        val batch = inFlight ?: return
        inFlight = null
        inFlightPkg = null
        for (sent in batch) {
            val prev = cools[sent.key]
            val failures = (prev?.failures ?: 0) + 1
            val hold = failureHoldMs(failures)
            cools[sent.key] = Cool(
                untilMs = nowMs + hold,
                verdicts = prev?.verdicts ?: 0,
                newerAtMs = null,
                failures = failures,
            )
            marksMap[sent.key] = TriageMark.Failed(sent.postedAtMs)
            firstSeen.remove(sent.key)
        }
    }

    fun abort() {
        inFlight = null
        inFlightPkg = null
    }

    fun budgetExhausted(nowMs: Long) {
        budgetDay = dayOf(nowMs)
    }

    fun clearBudgetLatch() {
        budgetDay = null
    }

    fun budgetLatched(nowMs: Long): Boolean {
        val d = budgetDay ?: return false
        if (d != dayOf(nowMs)) {
            budgetDay = null
            return false
        }
        return true
    }

    fun retryFailed(nowMs: Long): Int {
        nowRef = nowMs
        var count = 0
        val it = marksMap.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (e.value is TriageMark.Failed) {
                it.remove()
                val prev = cools[e.key]
                if (prev != null) {
                    cools[e.key] = prev.copy(untilMs = nowMs)
                }
                firstSeen[e.key] = nowMs - windowMs
                count++
            }
        }
        return count
    }

    fun clear() {
        records = emptyList()
        history = emptyMap()
        marksMap.clear()
        cools.clear()
        firstSeen.clear()
        inFlight = null
        inFlightPkg = null
        // surfaceKeysByApp intentionally survives clear() until next local day rollover.
    }

    private fun isCooling(key: String, nowMs: Long): Boolean {
        val cool = cools[key] ?: return false
        return nowMs < cool.untilMs
    }

    private fun rollover(nowMs: Long) {
        val today = dayOf(nowMs)
        if (today != surfaceDay) {
            surfaceDay = today
            surfaceKeysByApp.clear()
        }
        if (budgetDay != null && budgetDay != today) {
            budgetDay = null
        }
    }

    private fun dayOf(ms: Long): Long = Instant.ofEpochMilli(ms).atZone(zone()).toLocalDate().toEpochDay()

    companion object {
        const val WINDOW_MS = 20_000L
        const val SURFACE_CAP_PER_APP = 20
        const val SURFACE_COOLDOWN_MS = 30L * 60_000L
        val BACKOFF_MS: List<Long> = listOf(
            2L * 60_000L,
            5L * 60_000L,
            15L * 60_000L,
            30L * 60_000L,
        )

        fun cooldownMs(decision: TriageDecision, count: Int): Long {
            if (decision == TriageDecision.Surface) return SURFACE_COOLDOWN_MS
            val idx = (count - 1).coerceIn(0, BACKOFF_MS.lastIndex)
            return BACKOFF_MS[idx]
        }

        fun failureHoldMs(failures: Int): Long {
            val idx = (failures - 1).coerceIn(0, BACKOFF_MS.lastIndex)
            return BACKOFF_MS[idx]
        }

        fun decide(
            unlocked: Boolean,
            busy: Boolean,
            budgetAvailable: Boolean,
            apps: Map<String, PendingApp>,
            nowMs: Long,
            windowMs: Long,
            batchMax: Int,
            coolingUntilMs: Long? = null,
        ): TriagePlan {
            if (!unlocked) return TriagePlan.Idle(TriagePlan.Why.Locked)
            if (apps.isEmpty() && coolingUntilMs == null) return TriagePlan.Idle(TriagePlan.Why.Nothing)
            if (!budgetAvailable) return TriagePlan.Idle(TriagePlan.Why.BudgetUsedUp)
            if (busy) return TriagePlan.Idle(TriagePlan.Why.Busy)

            var bestPkg: String? = null
            var bestFirst = Long.MAX_VALUE
            var earliestWindowEnd = Long.MAX_VALUE

            for ((pkg, p) in apps) {
                val ready = p.count >= batchMax || (nowMs - p.firstAtMs) >= windowMs
                if (ready && p.firstAtMs < bestFirst) {
                    bestFirst = p.firstAtMs
                    bestPkg = pkg
                }
                val end = p.firstAtMs + windowMs
                if (end < earliestWindowEnd) earliestWindowEnd = end
            }
            if (bestPkg != null) return TriagePlan.Send(bestPkg)

            val wait = when {
                apps.isEmpty() && coolingUntilMs != null -> coolingUntilMs
                coolingUntilMs != null -> minOf(earliestWindowEnd, coolingUntilMs)
                else -> earliestWindowEnd
            }
            return TriagePlan.WaitUntil(wait)
        }
    }
}
