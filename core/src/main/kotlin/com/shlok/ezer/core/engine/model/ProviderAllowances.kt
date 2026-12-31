package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.scalar
import com.shlok.ezer.core.engine.net.str
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.usage.AllowanceMoney
import com.shlok.ezer.core.model.usage.AllowanceSource
import com.shlok.ezer.core.model.usage.ProviderAllowance
import com.shlok.ezer.core.model.usage.ResetPeriod
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.math.BigDecimal

/** Asks a service how much money the user has left there. Only what the service says itself is shown, never a guess. */
class ProviderAllowanceClient(private val http: OkHttpClient) {
    suspend fun query(source: AllowanceSource, apiKey: String): ProviderAllowance {
        val line = MediaLine(http, emptyMap(), ServiceErrors(""), Outside())
        val root = line.send(MediaLine.Ask(source.url.toHttpUrl(), timeoutSec = TIME_SEC), apiKey, { failure(it) }) { response, _ -> response.rootUpTo(MediaLine.SMALL) }
        return root?.let { read(source, it) } ?: throw ModelError.BadResponse()
    }

    private fun failure(refused: Refused): ModelError = when (refused.status) {
        401, 403 -> ModelError.Auth()
        429 -> refused.error as? ModelError.RateLimited ?: ModelError.RateLimited(null)
        else -> ModelError.Server(refused.status)
    }

    private fun read(source: AllowanceSource, root: JsonObject): ProviderAllowance? {
        val data = root.obj("data")
        return when (source) {
            AllowanceSource.DeepSeek -> root.objects("balance_infos").map { AllowanceMoney(it.money("total_balance") ?: return null, it.currency() ?: return null) }
                .ifEmpty { null }?.let(ProviderAllowance::Balance)
            AllowanceSource.Kimi -> data?.money("available_balance")?.takeIf { root.fine("0") }?.let(::dollars)
            AllowanceSource.SiliconFlow -> data?.money("totalBalance")?.takeIf { root.fine("20000") }?.let(::dollars)
            AllowanceSource.OpenRouter -> data?.takeIf { "limit_remaining" in it && "limit_reset" in it }?.let { ProviderAllowance.KeyLimit(it.money("limit_remaining")?.let { left -> AllowanceMoney(left, USD) }, RESETS[it.str("limit_reset")]) }
        }
    }

    private fun dollars(amount: BigDecimal) = ProviderAllowance.Balance(listOf(AllowanceMoney(amount, USD)))

    /** These services answer with status 200 also when something went wrong. */
    private fun JsonObject.fine(code: String) = (scalar("code") ?: code) == code && (this["status"] as? JsonPrimitive)?.booleanOrNull != false
    private fun JsonObject.money(key: String): BigDecimal? = scalar(key)?.takeIf { it.length <= MAX_DIGITS }?.toBigDecimalOrNull()
    private fun JsonObject.currency(): String? = str("currency")?.takeIf { it.length == 3 && it.all { letter -> letter in 'A'..'Z' } }

    private companion object {
        const val TIME_SEC = 10
        const val USD = "USD"
        const val MAX_DIGITS = 40
        val RESETS = mapOf("daily" to ResetPeriod.Daily, "weekly" to ResetPeriod.Weekly, "monthly" to ResetPeriod.Monthly)
    }
}
