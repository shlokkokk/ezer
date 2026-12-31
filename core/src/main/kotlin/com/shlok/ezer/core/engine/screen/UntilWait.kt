package com.shlok.ezer.core.engine.screen

import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.tool.Until
import com.shlok.ezer.core.tool.UntilOutcome
import kotlinx.coroutines.delay

/** Waits for what a step was meant to lead to. Stops early when something else comes up. */
internal class UntilWait(private val screen: ScreenPort, private val read: suspend () -> ScreenSnapshot?, private val clock: () -> Long, private val interrupted: () -> Boolean) {
    suspend fun run(until: Until): UntilOutcome {
        val start = clock()
        var now = read()
        var base = now
        var calm = false
        var odd: String? = null
        var seen = 0
        while (true) {
            val waited = clock() - start
            fun stopped(why: String) = UntilOutcome(false, why, waited)
            val s = now
            val before = base ?: s.also { base = it }
            val new = if (s != null && before != null) unexpected(before, s, until) else null
            // With something else on top, text may be covered instead of gone, or be another text.
            val holds = s != null && holds(until, s) && new == null
            if (holds && (calm || !until.stable)) return UntilOutcome(true, null, waited)
            // What is there for one look only is a screen on its way to the next.
            seen = if (new == odd) seen + 1 else 1
            odd = new
            if (new != null && (seen >= CONFIRM_READS || s?.web?.dialog != null)) return stopped(new)
            if (interrupted()) return stopped(UntilOutcome.NEW_MESSAGE)
            val left = until.timeoutMs - waited
            if (left <= 0) return stopped(UntilOutcome.TIMEOUT)
            // A calm screen says nothing before the rest is there.
            val from = clock()
            calm = if (holds) screen.waitStable(left.coerceAtMost(STABLE_SLICE_MS)) else false
            // After a change the screen gets a moment to come to rest.
            val gap = when {
                calm -> 0
                !holds && screen.awaitChange(left.coerceAtMost(POLL_MS)) -> MIN_GAP_MS
                else -> (from + MIN_GAP_MS).coerceAtMost(start + until.timeoutMs) - clock()
            }
            if (gap > 0) delay(gap)
            now = read()
        }
    }

    companion object {
        const val MIN_GAP_MS: Long = 200
        const val POLL_MS: Long = 500
        const val STABLE_SLICE_MS: Long = 1_500
        const val CONFIRM_READS: Int = 2
        private const val APPLICATION = "application"
        private val OVERLAYS = setOf(APPLICATION, "system")

        fun holds(until: Until, s: ScreenSnapshot): Boolean {
            val names = s.elements.map { it.name }
            fun shown(text: String) = names.any { text.lowercase() in it.lowercase() }
            // An empty screen is one that still loads, not one that has lost its text.
            return until.appears?.let(::shown) != false && until.gone?.let { names.isNotEmpty() && !shown(it) } != false && until.place?.let { inPlace(s, it) } != false
        }

        private fun inPlace(s: ScreenSnapshot, place: String) = s.packageName == place || s.web?.url?.contains(place) == true

        /** What came up between [base] and [now] that nobody waits for, or null. */
        fun unexpected(base: ScreenSnapshot, now: ScreenSnapshot, until: Until): String? {
            if (now.web?.dialog != null && base.web?.dialog == null) return UntilOutcome.POPUP
            if ((foreign(now) - foreign(base)).isNotEmpty()) return UntilOutcome.SYSTEM_DIALOG
            if (now.web == null && now.packageName != null && now.packageName != base.packageName) return UntilOutcome.APP_SWITCHED.takeIf { now.packageName != until.place }
            return UntilOutcome.POPUP.takeIf { now.packageName == base.packageName && own(now) > own(base) }
        }

        /** Windows of other apps on top. */
        private fun foreign(s: ScreenSnapshot) = s.windows.filter { it.type in OVERLAYS && it.packageName != null && it.packageName != s.packageName }.map { it.id }.toSet()

        private fun own(s: ScreenSnapshot) = s.windows.count { it.type == APPLICATION && it.packageName == s.packageName }
    }
}
