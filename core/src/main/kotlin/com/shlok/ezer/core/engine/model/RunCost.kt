package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.model.usage.PriceTable
import com.shlok.ezer.core.model.usage.Tariff
import com.shlok.ezer.core.model.usage.TaskCost
import com.shlok.ezer.core.model.usage.UsageSource
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant

/** The price lists the app knows. None at the moment, so no price is shown. */
object Tariffs {
    val all: List<Tariff> = emptyList()
    fun forEndpoint(baseUrl: String): Tariff? = all.firstOrNull { it.matches(baseUrl) }
}

/** Loads each price list once. One that could not be loaded is tried again. */
class PriceBook(private val http: OkHttpClient, private val tariffs: List<Tariff> = Tariffs.all) {
    private val lock = Mutex()
    private val tables = HashMap<String, PriceTable>()

    suspend fun table(tariffId: String): PriceTable? = lock.withLock {
        tables[tariffId] ?: tariffs.firstOrNull { it.id == tariffId }?.source(http)?.table()?.also { tables[tariffId] = it }
    }
}

/** What the calls of one task cost. The numbers are kept by price, because the price may only be known at the end. */
class RunCost(private val now: () -> Instant = Instant::now) {
    private data class Price(val tariff: String, val currency: String, val model: String, val bucket: Int)
    private class Tokens(var hit: Long = 0, var miss: Long = 0, var output: Long = 0)

    private val used = LinkedHashMap<Price, Tokens>()
    /** Some call has no known price. */
    private var incomplete = false

    internal fun add(source: UsageSource, usage: Usage?) = synchronized(this) {
        val tariff = source.tariff
        if (tariff == null || usage == null) {
            incomplete = true
            return@synchronized
        }
        val tokens = used.getOrPut(Price(tariff.id, tariff.currency, source.model, tariff.bucket(now()))) { Tokens() }
        tokens.hit += usage.cachedInputTokens
        tokens.miss += usage.inputTokens - usage.cachedInputTokens
        tokens.output += usage.outputTokens
    }

    fun tariffsWithUsage(): Set<String> = synchronized(this) { used.keys.mapTo(LinkedHashSet()) { it.tariff } }

    /** Null when nothing has a price. An unknown price is never taken for zero. */
    fun estimate(tables: Map<String, PriceTable?>): TaskCost? = synchronized(this) {
        // Amounts of two currencies cannot be added.
        val currency = used.keys.firstOrNull { tables[it.tariff]?.rates(it.model, it.bucket) != null }?.currency ?: return null
        var low = BigDecimal.ZERO
        var high = BigDecimal.ZERO
        var partial = incomplete
        for ((price, tokens) in used) {
            val rates = tables[price.tariff]?.rates(price.model, price.bucket)
            if (rates == null || price.currency != currency) {
                partial = true
                continue
            }
            low += rates.first.cost(tokens.hit, tokens.miss, tokens.output)
            high += rates.second.cost(tokens.hit, tokens.miss, tokens.output)
        }
        TaskCost(low.asText(), high.asText(), partial, currency)
    }

    private fun BigDecimal.asText() = setScale(MAX_DIGITS, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

    private companion object {
        const val MAX_DIGITS = 8
    }
}
