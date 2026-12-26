package com.shlok.ezer.core.engine.phone

import kotlin.random.Random

/** How long a task stays on a screen before it goes on, and how many screens it may open in one app. Without [random] nothing waits. */
class AppPacing(private val random: Random?, val limits: Limits = Limits(), val careful: Limits = Limits.CAREFUL, val screenCap: Int? = null) {
    data class Limits(
        val sameScreenMs: LongRange = 500L..1_200L,
        val newScreenMs: LongRange = 900L..2_000L,
        /** Reading time of a new screen. */
        val readMsPerChar: Long = 0, val maxReadMs: Long = 0,
        /** Now and then somebody looks up for a moment. */
        val pauseChance: Double = 0.05, val pauseMs: LongRange = 600L..1_500L,
        val maxDwellMs: Long = 3_500,
        /** Whether a new screen may be moved a little while waiting. */
        val idleScroll: Boolean = false,
    ) {
        companion object {
            /** For apps that are quick to lock an account. */
            val CAREFUL: Limits = Limits(900L..2_200L, 2_500L..5_000L, readMsPerChar = 15, maxReadMs = 8_000, pauseChance = 0.1, pauseMs = 2_000L..5_000L, maxDwellMs = 15_000, idleScroll = true)
        }
    }

    private class Stay(val since: Long, val ms: Long, val newScreen: Boolean, val limits: Limits)

    private var stay: Stay? = null
    private val screens = HashMap<String, Int>()
    private val lifted = HashSet<String>()

    val paced: Boolean get() = random != null

    /** Something was done in [app]. [counts]: the screen it led to is one the task asked for. */
    @Synchronized fun noteAction(app: String, now: Long, newScreen: Boolean, tempo: AppTempo = AppTempo.NORMAL, capped: Boolean = false, counts: Boolean = true) {
        if (random == null) return
        if (newScreen && capped && counts) screens.merge(app, 1, Int::plus)
        val limit = when (tempo) { AppTempo.FAST -> null; AppTempo.NORMAL -> limits; AppTempo.CAREFUL -> careful }
        stay = limit?.let {
            val base = random.within(if (newScreen) it.newScreenMs else it.sameScreenMs)
            Stay(now, base + if (random.nextDouble() < it.pauseChance) random.within(it.pauseMs) else 0, newScreen, it)
        }
    }

    /** What is left of the stay on a screen with this much text. */
    @Synchronized fun waitBefore(now: Long, textChars: Int = 0): Long {
        val s = stay ?: return 0
        val reading = if (s.newScreen) (textChars * s.limits.readMsPerChar).coerceIn(0, s.limits.maxReadMs) else 0
        val whole = minOf(s.ms + reading, s.limits.maxDwellMs)
        // A clock that was set back must not make the stay longer.
        return (s.since + whole - now).coerceIn(0, whole)
    }

    @Synchronized fun idleAllowed(): Boolean = stay?.let { it.newScreen && it.limits.idleScroll } == true

    @Synchronized fun screensIn(app: String): Int = screens[app] ?: 0

    @Synchronized fun capReached(app: String, capped: Boolean): Boolean = paced && capped && screenCap != null && app !in lifted && screensIn(app) >= screenCap

    /** Something was sent or bought in this app, so the task has business there and may go on. */
    @Synchronized fun outwardDone(app: String) { if (paced) lifted += app }

    @Synchronized fun userAnswered() = screens.clear()

    companion object {
        val Off: AppPacing = AppPacing(null)

        fun human(random: Random = Random.Default, limits: Limits = Limits(), careful: Limits = Limits.CAREFUL): AppPacing = AppPacing(random, limits, careful)
    }
}

internal fun Random.within(range: LongRange): Long = nextLong(range.first, range.last + 1)
