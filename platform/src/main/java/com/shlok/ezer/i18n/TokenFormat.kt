package com.shlok.ezer.i18n

import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.platform
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.roundToInt

/** Token counts and shares as shown in usage, run details and chat. */
object TokenFormat {
    val UNIT: String get() = S.platform.tokenUnit

    fun tokens(n: Long): String {
        if (n < 1_000) return n.toString()
        return formatMetricTokens(n, ::round3)
    }

    /** Chat usage shares the same K/M/B units in every language. Round only for display. */
    fun compactTokens(n: Long): String =
        if (n < 1_000) n.toString() else formatMetricTokens(n) { it.setScale(1, RoundingMode.HALF_UP) }

    private fun formatMetricTokens(n: Long, round: (BigDecimal) -> BigDecimal): String {
        for ((unit, size) in TOKEN_UNITS) {
            val v = round(BigDecimal.valueOf(n).divide(size))
            if (v < BigDecimal.valueOf(1_000) || unit == "B") return "${v.stripTrailingZeros().toPlainString()}$unit"
        }
        return n.toString()
    }

    private val TOKEN_UNITS = listOf("K" to BigDecimal.valueOf(1_000),
        "M" to BigDecimal.valueOf(1_000_000), "B" to BigDecimal.valueOf(1_000_000_000))

    private fun round3(v: BigDecimal): BigDecimal = v.setScale(
        when {
            v < BigDecimal.TEN -> 2
            v < BigDecimal(100) -> 1
            else -> 0
        },
        RoundingMode.HALF_UP,
    )

    fun percent(share: Double): String {
        if (share > 0 && share < 0.01) return "<1%"
        return "${(share * 100).roundToInt()}%"
    }
}
