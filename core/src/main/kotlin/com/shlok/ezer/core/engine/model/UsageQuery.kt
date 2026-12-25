package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.usage.ModelUsage
import com.shlok.ezer.core.model.usage.ProviderUsage
import com.shlok.ezer.core.model.usage.PurposeUsage
import com.shlok.ezer.core.model.usage.UsageBucket
import com.shlok.ezer.core.model.usage.UsageRange
import com.shlok.ezer.core.model.usage.UsageReport
import com.shlok.ezer.core.model.usage.UsageRow
import com.shlok.ezer.core.model.usage.UsageSnapshot
import com.shlok.ezer.core.model.usage.UsageStep
import com.shlok.ezer.core.model.usage.UsageTotals
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Makes the usage report from the rows of the ledger. */
object UsageQuery {
    const val MAX_DAILY_BARS = 45
    private const val HOURS = 24
    private const val WEEK = 7L

    /** [live] holds the names of the services that still exist. */
    fun report(snapshot: UsageSnapshot, range: UsageRange, now: Instant, zone: ZoneId, live: Map<String, String>): UsageReport {
        val bars = if (range is UsageRange.Last24Hours) Bars.hours(now, zone) else days(range, now.atZone(zone).toLocalDate()).let { (from, to) -> Bars.days(from, to, zone) }
        val rows = snapshot.rows.filter { bars.indexOf(it) != null }
        val totals = total(rows)
        val series = bars.starts.indices.map { ArrayList<UsageRow>() }.also { all -> rows.forEach { all[bars.indexOf(it)!!] += it } }.mapIndexed { at, inBar ->
            val byProvider = inBar.groupBy { it.key.providerId }.mapValues { (_, some) -> total(some).tokens }.filterValues { it > 0 }
            UsageBucket(bars.starts[at], byProvider.values.sum(), byProvider, bars.lastDays?.get(at))
        }
        // Colours go by this order, so it must not change with the range.
        val order = (live.keys + snapshot.rows.sortedWith(compareBy({ it.hour }, { it.key.providerId })).map { it.key.providerId }).withIndex().associate { (at, id) -> id to at }
        val providers = rows.groupBy { it.key.providerId }.map { (id, some) ->
            val sum = total(some)
            ProviderUsage(id, live[id] ?: snapshot.providerNames[id] ?: id, id !in live, sum, share(sum, totals), models(some, sum), order[id] ?: 0)
        }.sortedWith(compareByDescending<ProviderUsage> { it.totals.tokens }.thenBy { it.order })
        return UsageReport(range, bars.step, totals, series, providers)
    }

    /** Each share is one of the level above. */
    private fun models(rows: List<UsageRow>, all: UsageTotals) = rows.groupBy { it.key.model }.map { (model, some) ->
        val sum = total(some)
        val purposes = some.groupBy { it.key.purpose }.map { (purpose, part) -> total(part).let { PurposeUsage(purpose, it, share(it, sum)) } }
        ModelUsage(model, sum, share(sum, all), purposes.sortedByDescending { it.totals.tokens })
    }.sortedByDescending { it.totals.tokens }

    private fun total(rows: List<UsageRow>) = rows.fold(UsageTotals()) { sum, row -> sum + row.counts }
    private fun share(part: UsageTotals, all: UsageTotals) = if (all.tokens == 0L) 0.0 else part.tokens.toDouble() / all.tokens

    /** The first and the last day. A range that was given backwards is turned round. */
    fun days(range: UsageRange, today: LocalDate): Pair<LocalDate, LocalDate> = when (range) {
        UsageRange.Last24Hours -> today.minusDays(1) to today
        is UsageRange.LastDays -> today.minusDays(range.days.coerceAtLeast(1) - 1L) to today
        is UsageRange.Custom -> minOf(range.from, range.to) to maxOf(range.from, range.to)
    }

    /** The bars of the chart, and which one a row belongs to. */
    private class Bars(val step: UsageStep, val starts: List<LocalDateTime>, val lastDays: List<LocalDate>?, val indexOf: (UsageRow) -> Int?) {
        companion object {
            fun hours(now: Instant, zone: ZoneId): Bars {
                val last = Math.floorDiv(now.toEpochMilli(), UsageLedger.HOUR_MS)
                val first = last - HOURS + 1
                return Bars(UsageStep.Hour, (first..last).map { at(it).atZone(zone).toLocalDateTime() }, null) { row -> (row.hour - first).toInt().takeIf { row.hour in first..last } }
            }

            fun days(from: LocalDate, to: LocalDate, zone: ZoneId): Bars {
                val count = ChronoUnit.DAYS.between(from, to) + 1
                val width = if (count <= MAX_DAILY_BARS) 1L else WEEK
                val starts = (0 until count step width).map { from.plusDays(it) }
                val lastDays = if (width == 1L) null else starts.map { minOf(it.plusDays(width - 1), to) }
                return Bars(if (width == 1L) UsageStep.Day else UsageStep.Week, starts.map { it.atStartOfDay() }, lastDays) { row ->
                    val day = at(row.hour).atZone(zone).toLocalDate()
                    (ChronoUnit.DAYS.between(from, day) / width).toInt().takeIf { day in from..to }
                }
            }

            private fun at(hour: Long): Instant = Instant.ofEpochMilli(hour * UsageLedger.HOUR_MS)
        }
    }
}
