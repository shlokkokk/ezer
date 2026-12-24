package com.shlok.ezer.task

import com.shlok.ezer.task.R
import com.shlok.ezer.i18n.tr

data class ParallelLimit(val max: Int, val reason: String?)

object TaskCapacity {
    const val TOTAL = 4
    const val LOW_RAM = 2

    fun max(lowRam: Boolean): Int = if (lowRam) LOW_RAM else TOTAL
}

object ParallelCapability {
    const val MIN_SDK = 34
    const val DEFAULT_MAX = 2
    private const val MAX = 3

    fun detect(sdk: Int, lowRam: Boolean, userMax: Int): ParallelLimit = when {
        sdk < MIN_SDK -> ParallelLimit(1, tr(R.string.parallel_needs_14))
        lowRam -> ParallelLimit(1, tr(R.string.parallel_low_ram))
        else -> ParallelLimit(userMax.coerceIn(1, MAX), null)
    }
}
