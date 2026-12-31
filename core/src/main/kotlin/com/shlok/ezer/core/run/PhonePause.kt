package com.shlok.ezer.core.run

/** Phone control that the user has switched off for a while. [until] is null when only the user switches it on again. */
data class PhonePause(val until: Long?) {
    /** Milliseconds until it ends by itself, null when it does not. */
    fun left(now: Long): Long? = until?.let { (it - now).coerceAtLeast(0L) }

    companion object {
        const val HOUR_MS = 60 * 60_000L

        /**
         * What was saved, as it counts [now]. A saved end further away than the longest pause means that the clock of the
         * phone was set back, so it counts as over instead of holding phone control for longer than the user chose.
         */
        fun of(on: Boolean, until: Long, now: Long): PhonePause? = when {
            !on -> null
            until <= 0L -> PhonePause(null)
            until <= now || until - now > HOUR_MS -> null
            else -> PhonePause(until)
        }
    }
}
