package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.model.usage.UsageCounts
import com.shlok.ezer.core.model.usage.UsageKey
import com.shlok.ezer.core.model.usage.UsagePurpose
import com.shlok.ezer.core.model.usage.UsageRow
import com.shlok.ezer.core.model.usage.UsageSink
import com.shlok.ezer.core.model.usage.UsageSnapshot
import com.shlok.ezer.core.model.usage.UsageSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Counts tokens and calls per hour, service, model and purpose. [record] never waits for the disk. */
class UsageLedger(
    file: File, private val now: () -> Long = System::currentTimeMillis, private val flushDelayMs: Long = 2_000,
    private val keepDays: Int = KEEP_DAYS, private val zone: () -> ZoneId = ZoneId::systemDefault,
) : UsageSink {
    private val file = UsageFile(file, now)
    private val lock = Any()
    /** Held while the disk is used, and always taken before [lock]. */
    private val disk = Any()

    private var rows = LinkedHashMap<UsageSlot, UsageCounts>()
    private val names = LinkedHashMap<String, String>()
    private var loaded = false
    private var dirty = false
    private var planned = false

    private val changes = MutableStateFlow(0L)
    /** Another number after every record. */
    val version: StateFlow<Long> = changes.asStateFlow()

    private val writer by lazy {
        ScheduledThreadPoolExecutor(1) { Thread(it, "usage-ledger").apply { isDaemon = true } }.apply {
            setKeepAliveTime(flushDelayMs + 1_000, TimeUnit.MILLISECONDS)
            allowCoreThreadTimeOut(true)
        }
    }

    override fun record(source: UsageSource, usage: Usage?) = record(source, usage, 1)

    override fun record(source: UsageSource, usage: Usage?, httpAttempts: Int) {
        val time = now()
        val hour = Math.floorDiv(time, HOUR_MS)
        val slot = UsageSlot(hour, midnightWithin(hour, time), UsageKey(source.providerId, source.model, source.purpose))
        val plan = synchronized(lock) {
            rows.merge(slot, UsageCounts.of(usage, httpAttempts), UsageCounts::plus)
            if (source.providerName.isNotBlank()) names[source.providerId] = source.providerName
            dirty = true
            changes.value++
            !planned.also { planned = true }
        }
        if (plan) writer.schedule({ quietly { flush() } }, flushDelayMs, TimeUnit.MILLISECONDS)
    }

    /** A new day may start inside an hour of the world clock. What comes after that gets its own row. */
    private fun midnightWithin(hour: Long, time: Long): Int = (startOfDay(time) - hour * HOUR_MS).takeIf { it in 1 until HOUR_MS }?.toInt() ?: 0

    private fun startOfDay(time: Long): Long = zone().let { Instant.ofEpochMilli(time).atZone(it).toLocalDate().atStartOfDay(it).toInstant().toEpochMilli() }

    /** All hours, the oldest first. Reads the file the first time. */
    fun snapshot(): UsageSnapshot {
        load()
        return synchronized(lock) {
            val hours = LinkedHashMap<Pair<Long, UsageKey>, UsageCounts>()
            for ((slot, counts) in rows) hours.merge(slot.hour to slot.key, counts, UsageCounts::plus)
            UsageSnapshot(hours.map { (at, counts) -> UsageRow(at.first, at.second, counts) }.sortedBy { it.hour }, names.toMap())
        }
    }

    fun proactiveTokensToday(): Long = proactiveToday { it.input + it.output }
    fun proactiveCallsToday(): Long = proactiveToday { it.calls }

    private fun proactiveToday(what: (UsageCounts) -> Long): Long {
        load()
        val start = startOfDay(now())
        return synchronized(lock) { rows.entries.sumOf { (slot, counts) -> if (slot.key.purpose == UsagePurpose.Proactive && slot.hour * HOUR_MS + slot.offsetMs >= start) what(counts) else 0L } }
    }

    private fun load(): Unit = synchronized(disk) {
        if (synchronized(lock) { loaded }) return
        // A file that cannot be read now is tried again later, and is not written over until then.
        val saved = try { file.read() } catch (e: IOException) { return }
        synchronized(lock) {
            val all = LinkedHashMap(saved.rows)
            for ((slot, counts) in rows) all.merge(slot, counts, UsageCounts::plus)
            rows = all
            for ((id, name) in saved.names) names.putIfAbsent(id, name)
            loaded = true
        }
    }

    /** Writes what is new. */
    fun flush(): Unit = synchronized(disk) {
        load()
        val data = synchronized(lock) {
            planned = false
            if (!dirty || !loaded) return
            val oldest = Math.floorDiv(now(), HOUR_MS) - keepDays * 24L
            rows.keys.removeAll { it.hour < oldest }
            val kept = rows.keys.mapTo(HashSet()) { it.key.providerId }
            names.keys.retainAll(kept)
            dirty = false
            UsageData(LinkedHashMap(rows), LinkedHashMap(names))
        }
        try {
            file.write(data)
        } catch (e: IOException) {
            // The next record plans another try.
            synchronized(lock) { dirty = true }
        }
    }

    companion object {
        const val KEEP_DAYS = 400
        const val HOUR_MS = 3_600_000L
    }
}
