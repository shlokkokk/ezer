package com.shlok.ezer.core.engine.screen

import kotlin.math.abs
import kotlin.math.min
import kotlin.random.Random

/** Small scrolls while one waits on a page, the way a reader does it. */
class IdleScroll(private val random: Random, val limits: Limits = Limits()) {
    /** [fraction]: of the height of the screen, negative is up again. */
    data class Step(val atMs: Long, val fraction: Double)

    /** [count]: how many scrolls. [maxTotal]: how much finger movement in all. [maxNet]: how far down at the end. [leadMs], [tailMs]: quiet at both ends. [gapMs]: between two. */
    data class Limits(
        val minWaitMs: Long = 3_000, val count: IntRange = 1..3, val stepFraction: ClosedFloatingPointRange<Double> = 0.06..0.16, val upChance: Double = 0.25,
        val maxTotal: Double = 0.45, val maxNet: Double = 0.3, val leadMs: Long = 800, val tailMs: Long = 1_200, val gapMs: Long = 700,
    )

    fun plan(waitMs: Long): List<Step> {
        val room = waitMs - limits.leadMs - limits.tailMs
        if (waitMs < limits.minWaitMs || room < 0) return emptyList()
        val most = if (limits.gapMs <= 0) limits.count.last else min(limits.count.last.toLong(), room / limits.gapMs + 1).toInt()
        val moves = moves(if (most <= limits.count.first) most else random.nextInt(limits.count.first, most + 1))
        // What is left after the gaps is shared out by chance.
        val free = room - limits.gapMs * (moves.size - 1).coerceAtLeast(0)
        val extra = List(moves.size) { random.nextLong(free + 1) }.sorted()
        return moves.mapIndexed { i, m -> Step(limits.leadMs + limits.gapMs * i + extra[i], m) }
    }

    private fun moves(count: Int): List<Double> {
        val moves = ArrayList<Double>()
        var down = 0.0
        repeat(count) {
            val size = random.nextDouble(limits.stepFraction.start, limits.stepFraction.endInclusive).coerceAtMost(limits.maxTotal - moves.sumOf(::abs))
            val up = down > 0 && random.nextDouble() < limits.upChance
            val step = size.coerceAtMost(if (up) down else limits.maxNet - down)
            if (step < MIN_STEP) return@repeat
            moves += if (up) -step else step
            down += moves.last()
        }
        return moves
    }

    private companion object { const val MIN_STEP = 0.02 }
}
