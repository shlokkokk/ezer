package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.action.ActionRecorder
import com.shlok.ezer.core.engine.agent.end.StopRules
import com.shlok.ezer.core.engine.agent.loop.Closeout
import com.shlok.ezer.core.engine.agent.loop.NothingDone
import com.shlok.ezer.core.engine.agent.loop.ReplyCalls
import com.shlok.ezer.core.engine.agent.loop.ReviewFacts
import com.shlok.ezer.core.engine.agent.loop.TurnPolicy
import com.shlok.ezer.core.engine.agent.progress.CompletionPlanBlock
import com.shlok.ezer.core.engine.agent.progress.TaskProgressTracker
import com.shlok.ezer.core.engine.agent.talk.AnswerCarry
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.engine.screen.session.action
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.safety.verify.AnswerSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.map

/** Turns an answer into the result of the task, once it was checked. */
internal class TaskEnd(
    private val loop: AgentLoop, private val talk: TaskTalk, private val offer: ToolOffer, private val recorder: ActionRecorder,
    private val progress: TaskProgressTracker, private val earlierGoals: List<String>,
) {
    private val tools = loop.tools

    /** The pictures that were kept, by step. */
    val media = HashMap<Int, MutableList<Int>>()

    /** Something long the model said before its last action. A short answer after it may leave that out. */
    private var body: String? = null
    private var doubted = false

    fun carry(said: String?) { body = said?.takeIf(AnswerCarry::isBody) }

    /** The text of an answer without what it says about its progress, which is noted here. */
    fun readProgress(reply: ModelReply, step: Int): String {
        val parsed = CompletionPlanBlock.extract(reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }.trim())
        parsed.stage?.let { loop.stages?.reported(it) }
        progress.acceptParsed(parsed, step)
        return parsed.text
    }

    fun record(step: Int, reply: ModelReply, used: ChatModel, text: String, tool: String?, args: String?, at: Long, latencyMs: Long, waitedMs: Long) = RunEvent.ModelReply(
        loop.now(), step, loop.detail(text), tool, args, reply.usage?.inputTokens, reply.usage?.outputTokens, reply.usage?.cachedInputTokens, latencyMs,
        model = used.name, role = if (loop.caller.recordRoles) loop.caller.roleOf(used) else null, retryWaitMs = waitedMs, group = loop.caller.groupOf(used), repliedAtMs = at,
    )

    /** Null when the model has to look again because not all of its answer could be found. That happens once, and only if it [mayAskAgain]. */
    suspend fun conclude(reply: String, step: Int, facts: ReviewFacts, mayAskAgain: Boolean): TaskState? {
        val answer = AnswerCarry.merge(body, reply)
        if (!loop.reviewFinalAnswer) {
            val sources = loop.review.sourcesOnly(talk.task, answer, media).also(::recordSources)
            return TaskState.Succeeded(tools.secrets.fill(answer), verified = false, sources = sources, reviewed = false)
        }
        val r = loop.review.review(talk.task, answer, step, facts, earlierGoals, media) {
            loop.show(TaskState.Running(step, AgentLoop.VERIFYING_NOTE, reason = AgentLoop.VERIFYING_NOTE, preview = (loop.state.value as? TaskState.Running)?.preview))
        }
        val missing = r.unconfirmed
        if (missing.isNotEmpty()) {
            if (mayAskAgain && !doubted) {
                doubted = true
                talk.tell(TurnPolicy.unconfirmed(r.gaps, r.objections))
                return null
            }
            loop.emit(RunEvent.Unconfirmed(loop.now(), step, missing.map(loop::detail)))
        }
        recordSources(r.sources)
        val said = tools.secrets.fill(answer)
        return if (missing.isEmpty()) TaskState.Succeeded(said, r.verified, r.note, r.sources, reviewed = r.reviewed)
        else TaskState.Succeeded(said, verified = false, note = AgentLoop.UNCONFIRMED_NOTE + missing.joinToString(", "), sources = r.sources, unconfirmed = missing)
    }

    /** For a task in which nothing was done, although the model was told so. Null when its words may be all that was wanted. */
    fun onlyTalked(said: String, step: Int, open: List<String>): TaskState? {
        val text = tools.secrets.fill(AnswerCarry.merge(body, said))
        if (NothingDone.asksForAct(talk.latestWords)) return StopRules.nothingDone(text)
        if (open.isEmpty()) return null
        loop.emit(RunEvent.Unconfirmed(loop.now(), step, open.map(loop::detail)))
        return TaskState.Succeeded(text, verified = false, note = AgentLoop.UNCONFIRMED_NOTE + open.joinToString(", "), unconfirmed = open)
    }

    private fun recordSources(sources: List<AnswerSource>) { if (sources.isNotEmpty()) loop.emit(RunEvent.Sources(loop.now(), sources)) }

    /** The model gets one more turn to say what came of the task, without doing anything more. What the user writes meanwhile gives it another. */
    suspend fun lastTurn(step: Int, facts: ReviewFacts, why: Closeout): TaskState {
        talk.tell(TurnPolicy.closeout(why, progress.state(step)))
        for (attempt in 1..ATTEMPTS) {
            talk.takeSteers()
            talk.addState(step, progress.pending(step))
            loop.show(TaskState.Running(step, "", progress = progress.state(step)))
            val asked = loop.now()
            val (reply, used) = try {
                loop.caller.askRouted(talk.history, TurnPolicy.finalTools(offer.current, tools::verb), step, onText = talk.preview(step))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                break
            }
            val text = readProgress(reply, step)
            talk.addAnswer(reply, used, text)
            val calls = ReplyCalls(reply.parts) { progress.acceptParsed(it, step) }
            val giveUp = calls.actions.find { tools.verb(it.name) in TurnPolicy.FINAL_VERBS }
            val waited = loop.caller.lastRetryWaitMs
            val at = loop.now()
            val args = giveUp?.let { Redactor.args(tools.verb(it.name), it.argsJson, secretField = false) }
            loop.emit(record(step, reply, used, text, giveUp?.name, args, at, at - asked - waited, waited))
            if (attempt < ATTEMPTS && talk.steered) {
                if (!calls.isEmpty) talk.history += calls.results()
                if (talk.goOnAfterAnswer()) continue
                // The user took it back in the last moment.
                if (!calls.isEmpty) talk.history.removeAt(talk.history.lastIndex)
            }
            if (giveUp != null) {
                val started = loop.now()
                val exec = tools.executeRead(giveUp)
                recorder.result(step, giveUp.name, tools.verb(giveUp.name), exec.content, exec.record, null, null, loop.now() - started, "model", giveUp.id)
                return StopRules.afterFinalTurn(exec.outcome, loop.maxSteps)
            }
            if (calls.action == null && !calls.isEmpty && text.isEmpty()) { talk.history += calls.results(); continue }
            if (calls.action != null || text.isEmpty() || reply.stopReason == StopReason.MaxTokens) break
            return conclude(text, step, facts, mayAskAgain = false)!!
        }
        return StopRules.closeoutFailed(why, loop.maxSteps)
    }

    private companion object { const val ATTEMPTS = 3 }
}
