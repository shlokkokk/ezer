package com.shlok.ezer.settings

import com.shlok.ezer.diag.EzerLog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.usage.AllowanceMoney
import com.shlok.ezer.core.model.usage.AllowanceSource
import com.shlok.ezer.core.model.usage.ProviderAllowance
import com.shlok.ezer.core.engine.model.ProviderAllowanceClient
import com.shlok.ezer.core.model.usage.ResetPeriod
import com.shlok.ezer.i18n.uiLocale
import java.text.NumberFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.data

private val allowanceClient by lazy { ProviderAllowanceClient(ProviderStore.modelHttp) }

class AllowanceQuery internal constructor(source: AllowanceSource?) {
    var value: ProviderAllowance? by mutableStateOf(null)
    var loading: Boolean by mutableStateOf(source != null)
}

@Composable
fun rememberAllowanceQuery(
    provider: Provider, source: AllowanceSource?, store: ProviderStore, revision: Long,
): AllowanceQuery {
    val query = remember(provider.baseUrl, source, revision) { AllowanceQuery(source) }
    if (source != null) {
        LaunchedEffect(provider.baseUrl, source, revision) {
            val result = try {
                withContext(Dispatchers.IO) {
                    store.allowanceKey(provider, revision)?.takeIf { it.isNotBlank() }?.let { allowanceClient.query(source, it) }
                }
            } catch (error: ModelError) {
                EzerLog.w("EzerAllowance", "Provider allowance query failed (${source.name}, ${error.javaClass.simpleName})")
                null
            } catch (_: IllegalArgumentException) {
                EzerLog.w("EzerAllowance", "Provider allowance request invalid (${source.name})")
                null
            }
            if (store.matchesAllowanceConnection(provider, revision)) {
                query.value = result
                query.loading = false
            }
        }
    }
    return query
}

fun allowanceText(value: ProviderAllowance): String = when (value) {
    is ProviderAllowance.Balance -> S.data.usageAllowanceBalance(amounts = value.amounts.joinToString(" · ", transform = ::formatAmount))
    is ProviderAllowance.KeyLimit -> {
        val remaining = value.remaining
        if (remaining == null) S.data.usageAllowanceNoKeyLimit else {
            val reset = when (value.reset) {
                ResetPeriod.Daily -> S.data.usageAllowanceResetDaily
                ResetPeriod.Weekly -> S.data.usageAllowanceResetWeekly
                ResetPeriod.Monthly -> S.data.usageAllowanceResetMonthly
                null -> null
            }
            listOfNotNull(S.data.usageAllowanceKeyLimit(amount = formatAmount(remaining)), reset).joinToString(" · ")
        }
    }
}

private fun formatAmount(money: AllowanceMoney): String {
    val number = NumberFormat.getNumberInstance(uiLocale()).apply {
        maximumFractionDigits = money.amount.stripTrailingZeros().scale().coerceIn(2, 12)
        minimumFractionDigits = 2
    }
    return "${number.format(money.amount)} ${money.currency}"
}
