package com.shlok.ezer.core.engine.agent.loop

import com.shlok.ezer.core.agent.RunOutcome
import com.shlok.ezer.core.agent.RunProgress
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.action.ActionExecutor
import com.shlok.ezer.core.engine.agent.context.ContextBuilder
import com.shlok.ezer.core.engine.agent.model.StepTrack
import com.shlok.ezer.core.engine.agent.progress.LearnGate
import com.shlok.ezer.core.engine.replay.ReplayOutcome
import com.shlok.ezer.core.engine.replay.Replayer
import com.shlok.ezer.core.engine.replay.RouteMatcher
import com.shlok.ezer.core.engine.replay.RouteStore
import com.shlok.ezer.core.engine.screen.map.ScreenMapStore
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.learn.replay.Route
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.screen.observation.tag
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive

/** Goes a way that worked before without asking the model for each step. Where it no longer fits, the model takes over from there. */
internal class RouteReplay(
    private val routes: RouteMatcher,
    private val tools: ToolDispatcher,
    private val gate: suspend () -> Unit,
    private val show: (TaskState.Running) -> Unit,
    private val emit: (RunEvent) -> Unit,
    private val clock: () -> Long,
    private val screenMaps: ScreenMapStore? = null,
) {
    private var replayed: Pair<Route, ReplayOutcome>? = null
    fun reset() { replayed = null }

    /** Null when there is no known way. Otherwise where it ended, with everything the model has to know in [history]. */
    suspend fun run(task: String, history: MutableList<Message>, executor: ActionExecutor, ctx: ContextBuilder, track: StepTrack): Place? {
        val choice = orNull { withContext(Dispatchers.IO) { routes.choose(task) } } ?: return null
        val route = choice.route
        val total = route.steps.size
        fun at(step: Int) = show(TaskState.Running(0, REPLAY_NOTE, progress = RunProgress.Replay(step, total)))
        at(1)
        val out = Replayer(tools, executor, gate = gate, sink = object : RunSink {
            override fun event(e: RunEvent) {
                emit(e)
                if (e is RunEvent.Replay && e.matched && e.step < e.total) at(e.step + 1)
            }
            override fun media(mediaId: Int, png: ByteArray) = Unit
        }, clock = clock, graph = route.packages.firstOrNull()?.let { orNull { screenMaps?.load(it) } }).run(choice)
        replayed = route to out

        var switchedOff = false
        update(route.id) { r -> afterRun(r, out).also { switchedOff = it.disabled && !r.disabled }.copy(lastUsedMs = clock()) }
        if (switchedOff) emit(RunEvent.State(clock(), RouteStore.SWITCHED_OFF, route.id))

        val steps = route.steps.map { Replayer.describe(it, choice.slots) }
        return handOver(told(out, steps), history, ctx).also { track.markRecovery() }
    }

    /** A way that fails at the same place again and again is not tried any more. One that is only held up there gets more chances. */
    private fun afterRun(r: Route, out: ReplayOutcome): Route {
        if (out !is ReplayOutcome.Diverged) return r.copy(consecutiveBlocked = 0, blockedStep = null)
        if (out.blocked) {
            val times = if (r.blockedStep == out.done) r.consecutiveBlocked + 1 else 1
            return r.copy(consecutiveBlocked = times, blockedStep = out.done, disabled = r.disabled || times >= ROUTE_BLOCKED_TO_DISABLE)
        }
        val times = if (r.missStep == out.done) r.consecutiveMisses + 1 else 1
        return r.copy(
            consecutiveMisses = times, missStep = out.done, consecutiveBlocked = 0, blockedStep = null, disabled = r.disabled || times >= ROUTE_MISSES_TO_DISABLE,
        )
    }

    private fun told(out: ReplayOutcome, steps: List<String>): String {
        val done = steps.take(out.done).withIndex().joinToString("\n") { (i, step) -> "${i + 1}. $step" }
        val next = when (out) {
            is ReplayOutcome.Completed -> return Feedback.format("replay.completed", "total" to steps.size, "steps" to done)
            is ReplayOutcome.StoppedForConfirmation -> Feedback.format("replay.stopped", "step" to (out.done + 1), "action" to steps[out.done])
            is ReplayOutcome.Diverged -> listOfNotNull(Feedback.format(
                if (out.executed) "replay.diverged_executed" else "replay.diverged_skipped", "step" to (out.done + 1), "expected" to out.expected, "seen" to out.seen,
                "error" to out.error?.let { Feedback.format("replay.error_code", "code" to it) }.orEmpty(),
            ), out.screenMap?.let { Feedback.format("replay.screen_map", "map" to it) }).joinToString("")
        }
        return Feedback.format("replay.progress", "done" to out.done, "total" to steps.size, "steps" to done.ifEmpty { Feedback["replay.no_steps"] }, "next" to next)
    }

    /** The model gets the screen as if it had looked itself. */
    private suspend fun handOver(head: String, history: MutableList<Message>, ctx: ContextBuilder): Place? {
        fun handedBack(note: String) = Feedback.format("replay.handback", "head" to head, "note" to Feedback[note])
        val look = Part.ToolCall(HANDBACK_ID, tools.index.nameOf(Verb.ListElements, tools.surface).orEmpty(), "{}")
        val seen: ToolExecution? = orNull { tools.executeRead(look, 0).takeIf { it.content["ok"] == JsonPrimitive(true) } }
        if (seen == null) {
            history += ctx.notice(Feedback["replay_source"], handedBack("replay_no_screen"))
            return null
        }
        history += Message(Role.Assistant, listOf(Part.Text(handedBack("replay_screen_header")), look), Author.Ezer)
        history += Message(Role.Tool, listOf(Part.ToolResult(HANDBACK_ID, seen.content.toString(), isError = false, seen.observations.map { it.tag })), Author.Ezer)
        tools.imageNow()?.let { (png, id) -> history += Message(Role.User, listOf(Part.Text(Feedback["action_frame_note"]), tools.modelImage(png, id)), Author.Ezer) }
        return seen.place
    }

    /** A way only counts as good again when the whole task was. */
    suspend fun noteResult(end: TaskState, outcome: RunOutcome) {
        val (route, out) = replayed ?: return
        if (out is ReplayOutcome.Completed && LearnGate.done(end, outcome)) {
            update(route.id) { it.copy(successes = it.successes + 1, consecutiveMisses = 0, missStep = null, consecutiveBlocked = 0, blockedStep = null) }
        }
    }

    private suspend fun update(id: String, change: (Route) -> Route) { orNull { withContext(Dispatchers.IO) { routes.store.update(id, change) } } }

    /** What was learned is a help only: without it the task goes on as usual. */
    private inline fun <T> orNull(what: () -> T?): T? = try { what() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    companion object {
        const val REPLAY_NOTE = "Following the previous approach"
        const val ROUTE_MISSES_TO_DISABLE = 2
        const val ROUTE_BLOCKED_TO_DISABLE = 5
        private const val HANDBACK_ID = "replay_handback"
    }
}
