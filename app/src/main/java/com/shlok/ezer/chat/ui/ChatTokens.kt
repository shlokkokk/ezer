package com.shlok.ezer.chat.ui

import com.shlok.ezer.R
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.i18n.uiLocale
import com.shlok.ezer.core.model.usage.TaskCost
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Currency
import com.shlok.ezer.settings.ui.UsageCopy

object ChatTokensCopy {
    
    fun amount(n: Long): String = "${UsageCopy.tokens(n)} ${UsageCopy.UNIT}"

    
    fun cost(estimate: TaskCost): String? {
        val min = estimate.min?.toBigDecimalOrNull() ?: return null
        val max = estimate.max?.toBigDecimalOrNull() ?: return null
        val formatter = NumberFormat.getCurrencyInstance(uiLocale()).apply {
            currency = Currency.getInstance(estimate.currency)
            minimumFractionDigits = 2
            maximumFractionDigits = 2
            roundingMode = RoundingMode.HALF_UP
        }
        val lower = formatter.format(min)
        val upper = formatter.format(max)
        val amount = if (lower == upper) lower else "$lower–$upper"
        val result = tr(R.string.chat_task_cost_estimate, amount)
        return if (estimate.partial) tr(R.string.chat_task_cost_partial, result) else result
    }
}
