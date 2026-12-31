package com.shlok.ezer.core.model.usage

import com.shlok.ezer.core.engine.run.record.RunMeter
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.engine.run.record.ConversationTokens
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunMetrics
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneOffset

private val base = Rates(BigDecimal("0.20"), BigDecimal("1.80"), BigDecimal("3"))
private val peak = Rates(BigDecimal("0.40"), BigDecimal("3.60"), BigDecimal("6"))
private val table = PriceTable { model, bucket ->
    if (model != "acme-flash" && model != "acme-flash-legacy") null
    else if (bucket == 1) base to peak else base to base
}

class PricingTest {
    private object FakeTariff : Tariff {
        override val id = "acme"
        override val currency = "USD"
        override fun matches(baseUrl: String) = false
        override fun bucket(time: Instant) = if (time.atZone(ZoneOffset.UTC).hour in 4..5) 1 else 0
        override fun source(http: OkHttpClient) = PriceSource { table }
    }

    @Test fun calculatesCachePricesAndOnlyShowsARangeInPossiblePeakWindows() {
        val usage = Usage(1_000_000, 1_000_000, 500_000)
        val cost = RunCost()
        cost.add(FakeTariff, "acme-flash", Instant.parse("2026-11-02T01:00:00Z"), usage, 1)
        cost.add(FakeTariff, "acme-flash", Instant.parse("2026-11-02T04:00:00Z"), usage, 1)
        cost.add(FakeTariff, "acme-flash-legacy", Instant.parse("2026-11-01T01:00:00Z"), usage, 1)
        assertEquals(setOf("acme"), cost.tariffsWithUsage())
        assertEquals(TaskCost("12", "16", currency = "USD"), cost.estimate(mapOf("acme" to table)))
    }

    @Test fun marksUnpricedRequestsAndMissingUsageWithoutCountingThemAsFree() {
        val tables = mapOf("acme" to table)
        val cost = RunCost()
        cost.add(null, "gpt-x", time, Usage(100, 100), 1)
        assertNull(cost.estimate(tables))
        cost.add(FakeTariff, "acme-unknown", time, Usage(100, 100), 1)
        assertEquals(TaskCost(partial = true, currency = "USD"), cost.estimate(tables))
        cost.add(FakeTariff, "acme-flash", time, Usage(1_000_000, 1_000_000, 500_000), 2)
        cost.add(FakeTariff, "acme-flash", time, null, 1)
        assertEquals(TaskCost("4", "4", partial = true, currency = "USD"), cost.estimate(tables))
        assertEquals(TaskCost(partial = true, currency = "USD"), cost.estimate(mapOf("acme" to null)))
    }

    @Test fun noBuiltInTariffClaimsAnEndpoint() {
        assertNull(Tariffs.forEndpoint("https://api.deepseek.com/v1"))
        assertNull(Tariffs.forEndpoint("https://api.openai.com/v1"))
    }

    @Test fun preservesOptionalCostInRunRecordsAndAlignsTheDisplayedTokens() {
        val tally = RunUsageTally()
        tally.add(Usage(10, 5), 1)
        tally.add(Usage(4, 2), 1)
        val cost = TaskCost("0.1", "0.2")
        val event = tally.event(10, cost)
        val decoded = RunEvent.decode(RunEvent.encode(event)) as RunEvent.ModelCalls
        assertEquals(cost, decoded.cost)
        val metrics = checkNotNull(RunMeter.of(listOf(
            RunEvent.TaskStarted(0, "Check the weather", "deepseek-flash"),
            RunEvent.ModelReply(5, 1, "", null, null, 10, 5, 0, 4),
            decoded,
        )))
        assertEquals(cost, metrics.cost)
        assertEquals(15L, ConversationTokens.turn(metrics))
        assertEquals(21L, ConversationTokens.turn(metrics, includeSideCalls = true))
        assertNull((RunEvent.decode(RunEvent.encode(tally.event(10))) as RunEvent.ModelCalls).cost)
        val old = """{"type":"model_calls","atMs":1,"calls":1,"unreported":0,"inputTokens":1,"outputTokens":1,"cachedTokens":0,"deepSeekCost":{"minCny":"0.1","maxCny":"0.2"}}"""
        assertEquals(TaskCost("0.1", "0.2", currency = "USD"), (RunEvent.decode(old) as RunEvent.ModelCalls).cost)
    }

    private val time = Instant.parse("2026-11-01T01:00:00Z")
}
