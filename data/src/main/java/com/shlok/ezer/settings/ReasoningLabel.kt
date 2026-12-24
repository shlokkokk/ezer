package com.shlok.ezer.settings

import androidx.compose.runtime.Composable
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.data

@Composable
fun reasoningLabel(effort: String?): String = when (effort) {
    null -> S.data.modelReasoningDefault
    "none" -> S.data.modelReasoningNone
    "minimal" -> S.data.modelReasoningMinimal
    "low" -> S.data.modelReasoningLow
    "medium" -> S.data.modelReasoningMedium
    "high" -> S.data.modelReasoningHigh
    "xhigh" -> S.data.modelReasoningXhigh
    "max" -> S.data.modelReasoningMax
    else -> effort
}
