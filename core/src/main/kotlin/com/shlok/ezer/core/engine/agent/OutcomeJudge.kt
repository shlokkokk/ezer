package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.prompt.Prompts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

enum class RunOutcome(val wire: String) {
    Done("done"),
    Partial("partial"),
    NotPossible("not_possible"),
    Preview("preview"),
    Unknown("unknown");

    companion object {
        fun of(wire: String?): RunOutcome =
            entries.firstOrNull { it.wire == wire?.trim()?.lowercase() } ?: Unknown
    }
}

object OutcomeJudge {
    const val DEFAULT_TIMEOUT_MS = 30_000L
    const val MAX_PRIOR_TURNS = 2
    const val MAX_PRIOR_TOKENS = 800

    suspend fun judge(
        model: ChatModel,
        goal: String,
        answer: String,
        priorTurns: List<String> = emptyList(),
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): RunOutcome {
        val clippedPrior = TokenEstimate.clip(
            priorTurns.takeLast(MAX_PRIOR_TURNS).joinToString("\n"),
            MAX_PRIOR_TOKENS,
        )
        val body = buildString {
            if (clippedPrior.isNotBlank()) append("Prior:\n").append(clippedPrior).append("\n\n")
            append("Goal: ").append(goal).append("\n")
            append("Final answer: ").append(answer)
        }
        val system = try {
            Prompts.role("outcome_judge")
        } catch (_: Exception) {
            "Classify the run outcome as one of: done, partial, not_possible, preview, unknown."
        }
        return withTimeoutOrNull(timeoutMs) {
            try {
                val reply = model.complete(
                    system = system,
                    messages = listOf(Message(Role.User, listOf(Part.Text(body)), Author.Ezer)),
                    tools = emptyList(),
                )
                val text = reply.parts.filterIsInstance<Part.Text>().joinToString(" ") { it.text }.trim().lowercase()
                RunOutcome.entries.firstOrNull { it.wire in text } ?: RunOutcome.Unknown
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                RunOutcome.Unknown
            }
        } ?: RunOutcome.Unknown
    }
}
