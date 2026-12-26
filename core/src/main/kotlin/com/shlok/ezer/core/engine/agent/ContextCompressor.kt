package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role

data class ContextLimits(
    val usable: Int,
    val trigger: Int,
    val target: Int,
    val margin: Int,
) {
    companion object {
        const val MARGIN_TOKENS = 13_000
        const val AFTER_COMPACTION = 0.5
        const val MIN_TRIGGER_SHARE = 0.5

        fun of(window: Int, triggerOverride: Int? = null, maxOutput: Int? = null): ContextLimits {
            if (window <= 0) return ContextLimits(0, 0, 0, 0)
            val usable = (window - OutputLimit.of(window, maxOutput)).coerceAtLeast(0)
            val margin = minOf(MARGIN_TOKENS, usable / 4)
            val floor = minOf((window * MIN_TRIGGER_SHARE).toInt(), usable)
            val trigger = (triggerOverride ?: (usable - margin)).coerceIn(floor, usable)
            val target = minOf((usable * AFTER_COMPACTION).toInt(), trigger - margin).coerceAtLeast(0)
            return ContextLimits(usable, trigger, target, margin)
        }
    }
}

data class Compressed(
    val messages: List<Message>,
    val foldedSteps: Int,
    val estimate: Int = TokenEstimate.of(messages),
    val rewritten: Boolean = false,
)

class ContextCompressor(
    private val limits: ContextLimits,
    private val keepRecent: Int = DEFAULT_KEEP,
    private val maxImages: Int = Int.MAX_VALUE,
    private val foldEvery: Int? = null,
) {
    fun noteBudget(): Int = (limits.target / 10).coerceIn(0, MAX_NOTE_BUDGET)

    fun compress(
        history: List<Message>,
        overhead: Int = 0,
        aggressive: Boolean = false,
        lastViewEstimate: Int? = null,
        invalidated: Boolean = false,
        calibrationScale: Double? = null,
    ): Compressed {
        val scale = calibrationScale ?: UNCALIBRATED_SCALE
        val rawSize = (TokenEstimate.of(history) * scale).toInt() + overhead
        val effectiveTrigger = if (lastViewEstimate != null && !invalidated) {
            maxOf(limits.trigger, (lastViewEstimate + overhead + limits.margin).coerceAtMost(limits.usable))
        } else {
            limits.trigger
        }

        val rounds = toolRounds(history)
        val shouldFoldByRounds = foldEvery != null && rounds > keepRecent + foldEvery
        val mustCompact = invalidated || aggressive || (limits.usable > 0 && rawSize > effectiveTrigger) || shouldFoldByRounds
        if (!mustCompact) {
            val limited = HistoryPruner.limitImages(history, maxImages)
            return Compressed(limited, foldedSteps = 0, rewritten = limited != history)
        }
        return compact(history, overhead, aggressive)
    }

    fun compact(history: List<Message>, overhead: Int = 0, aggressive: Boolean = false): Compressed {
        val target = (limits.target - overhead).coerceAtLeast(0)
        val window = (limits.usable - overhead).coerceAtLeast(0)

        if (!aggressive) {
            val pruned = HistoryPruner.prune(history, HistoryPruner.Cut(keepRecent))
            if (target == 0 || TokenEstimate.of(pruned) <= target) {
                val limited = HistoryPruner.limitImages(pruned, maxImages)
                return Compressed(limited, foldedSteps = 0, rewritten = limited != history)
            }
            val folded = fold(pruned, keepRecent)
            if (TokenEstimate.of(folded.messages) <= target) {
                val limited = HistoryPruner.limitImages(folded.messages, maxImages)
                return folded.copy(messages = limited, estimate = TokenEstimate.of(limited))
            }
        }

        val base = HistoryPruner.prune(history, HistoryPruner.LAST)
        val keeps = if (aggressive) {
            listOf(AGGRESSIVE_KEEP, 1).distinct()
        } else {
            listOf(keepRecent, AGGRESSIVE_KEEP, 1).distinct()
        }

        var chosen = Compressed(base, foldedSteps = 0, rewritten = base != history)
        for (keep in keeps) {
            val candidate = fold(base, keep)
            chosen = candidate
            if (target > 0 && TokenEstimate.of(candidate.messages) <= target) {
                break
            }
        }

        var msgs = chosen.messages
        if (window > 0 && TokenEstimate.of(msgs) > window) {
            msgs = HistoryPruner.shrinkOversized(msgs, window)
        }
        msgs = HistoryPruner.limitImages(msgs, maxImages)
        return Compressed(msgs, foldedSteps = chosen.foldedSteps, estimate = TokenEstimate.of(msgs), rewritten = true)
    }

    fun overflow(history: List<Message>, overhead: Int = 0): Compressed =
        compact(history, overhead, aggressive = true)

    private fun fold(history: List<Message>, keepRounds: Int): Compressed {
        val cutIndex = roundStartIndex(history, keepRounds)
        if (cutIndex <= 0) {
            return Compressed(history, foldedSteps = 0, rewritten = false)
        }
        val older = history.subList(0, cutIndex)
        val recent = history.subList(cutIndex, history.size)
        val userKept = older.filter { it.author == Author.User }
        val foldedCount = older.count { it.parts.any { p -> p is Part.ToolCall } }
        if (foldedCount == 0) {
            return Compressed(history, foldedSteps = 0, rewritten = false)
        }

        val budget = noteBudget().coerceAtLeast(120)
        val rawNote = buildFoldNote(older, foldedCount)
        val clippedNote = TokenEstimate.clip(rawNote, budget)
        val summary = Message(Role.User, listOf(Part.Text(clippedNote)), Author.Ezer)
        val combined = userKept + summary + recent
        return Compressed(combined, foldedSteps = foldedCount, rewritten = true)
    }

    private fun buildFoldNote(older: List<Message>, count: Int): String {
        val lines = mutableListOf<String>()
        lines += "[Summary of $count earlier step(s) folded to save context]"
        for (m in older) {
            for (p in m.parts) {
                if (p is Part.ToolCall) {
                    lines += "- Called ${p.name}"
                }
            }
        }
        return lines.joinToString("\n")
    }

    private fun toolRounds(history: List<Message>): Int =
        history.count { it.parts.any { p -> p is Part.ToolCall } }

    private fun roundStartIndex(history: List<Message>, keepRounds: Int): Int {
        if (keepRounds <= 0) return history.size
        var seen = 0
        for (i in history.lastIndex downTo 0) {
            if (history[i].parts.any { it is Part.ToolCall }) {
                seen++
                if (seen >= keepRounds) return i
            }
        }
        return 0
    }

    companion object {
        const val DEFAULT_KEEP = 12
        const val AGGRESSIVE_KEEP = 6
        const val UNCALIBRATED_SCALE = 1.2
        const val MAX_NOTE_BUDGET = 12_000
    }
}
