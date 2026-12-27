package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.engine.run.RunInbox
import com.shlok.ezer.core.engine.run.record.RunEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select

/**
 * Handles redirect-racing model calls, interrupted reply preservation,
 * and the 3-attempt closeout (`finalTurn`).
 */
object AgentLoopFinish {
    const val FINAL_TURN_ATTEMPTS = 3

    sealed interface ModelRaceResult {
        data class Replied(val result: CallResult) : ModelRaceResult
        data object Redirected : ModelRaceResult
    }

    suspend fun routedOrRedirect(
        inbox: RunInbox?,
        onStreamChunk: ((String) -> Unit)?,
        call: suspend (onText: ((String) -> Unit)?) -> CallResult,
    ): ModelRaceResult {
        if (inbox == null) {
            return ModelRaceResult.Replied(call(onStreamChunk))
        }
        return coroutineScope {
            val pending = async { call(onStreamChunk) }
            select<ModelRaceResult> {
                pending.onAwait { res -> ModelRaceResult.Replied(res) }
                inbox.redirects.onReceive {
                    pending.cancelAndJoin()
                    ModelRaceResult.Redirected
                }
            }
        }
    }

    fun keepInterrupted(
        history: MutableList<Message>,
        partialText: String,
        steers: List<RunInbox.UserSteer>,
        emit: (RunEvent) -> Unit,
        clock: () -> Long = System::currentTimeMillis,
    ) {
        if (steers.isEmpty()) return
        val trimmed = partialText.trim()
        if (trimmed.isNotEmpty()) {
            emit(RunEvent.State(clock(), "reply_interrupted", trimmed.take(200)))
            history += Message(Role.Assistant, listOf(Part.Text("[Interrupted partial reply]\n$trimmed")), Author.Ezer)
        }
    }

    fun keepFinished(
        steers: List<RunInbox.UserSteer>,
        emit: (RunEvent) -> Unit,
        clock: () -> Long = System::currentTimeMillis,
    ): Boolean {
        if (steers.isEmpty()) return false
        emit(RunEvent.State(clock(), "reply_finished_before_steer", steers.first().text.take(200)))
        return true
    }

    suspend fun finalTurn(
        reason: Closeout,
        step: Int,
        maxSteps: Int,
        history: MutableList<Message>,
        system: String,
        offeredTools: List<ToolSpec>,
        caller: ModelCaller,
        inbox: RunInbox?,
        emit: (RunEvent) -> Unit,
        clock: () -> Long = System::currentTimeMillis,
    ): TaskState.Terminal {
        val restricted = TurnPolicy.finalTools(offeredTools)
        AgentLoopPrep.appendNotice(history, TurnPolicy.closeout(reason))

        for (attempt in 0 until FINAL_TURN_ATTEMPTS) {
            val res = try {
                caller.askRouted(system, history, restricted)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return StopRules.modelFailed(e)
            }
            val reply = res.reply
            history += Message(Role.Assistant, reply.parts, Author.Ezer)
            caller.noteReply(history.last(), TokenEstimate.of(history), reply.usage)

            // Only attempts 0 and 1 accept steers to re-run; attempt 2 proceeds to closeout.
            if (attempt < 2 && inbox != null && inbox.hasSteers()) {
                val steers = inbox.takeSteers()
                AgentLoopPrep.appendSteers(history, steers, emit, clock)
                continue
            }

            val endCall = reply.parts.filterIsInstance<Part.ToolCall>().firstOrNull { it.name == "end_not_done" }
            if (endCall != null) {
                val msg = extractReason(endCall.argsJson)
                return TaskState.Failed(msg, FailKind.GaveUp, null)
            }

            val otherCalls = reply.parts.filterIsInstance<Part.ToolCall>()
            if (otherCalls.isNotEmpty()) {
                for (c in otherCalls) {
                    history += Message(
                        Role.Tool,
                        listOf(Part.ToolResult(c.id, "{\"ok\":false,\"error\":\"final_turn_only\"}", isError = true)),
                        Author.Ezer,
                    )
                }
                continue
            }

            val text = reply.parts.filterIsInstance<Part.Text>().joinToString("\n") { it.text }.trim()
            if (text.isNotEmpty() && reply.stopReason != StopReason.MaxTokens) {
                return TaskState.Succeeded(text, verified = false, reviewed = false)
            }
            if (attempt < FINAL_TURN_ATTEMPTS - 1) {
                AgentLoopPrep.appendNotice(history, TurnPolicy.afterEmpty(reply.stopReason == StopReason.MaxTokens))
            }
        }
        return StopRules.afterFinalTurn(reason, maxSteps)
    }

    private fun extractReason(argsJson: String): String {
        val re = Regex("\"reason\"\\s*:\\s*\"([^\"]+)\"")
        return re.find(argsJson)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
            ?: "The task could not be completed."
    }
}
