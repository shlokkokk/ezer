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

    
    fun cost(estimate: TaskCost): String? = com.shlok.ezer.i18n.TaskUiCopy.costEstimate(estimate)
}
