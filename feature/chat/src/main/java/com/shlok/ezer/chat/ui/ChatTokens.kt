package com.shlok.ezer.chat.ui

import com.shlok.ezer.feature.chat.R
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.i18n.uiLocale
import com.shlok.ezer.core.model.usage.TaskCost
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Currency
import com.shlok.ezer.i18n.TokenFormat

object ChatTokensCopy {
    
    fun amount(n: Long): String = "${TokenFormat.tokens(n)} ${TokenFormat.UNIT}"

    
    fun cost(estimate: TaskCost): String? = com.shlok.ezer.i18n.TaskUiCopy.costEstimate(estimate)
}
