package com.shlok.ezer.core.agent

import com.shlok.ezer.core.action.ActionExecutor
import com.shlok.ezer.core.engine.screen.map.ScreenMapStore
import com.shlok.ezer.core.learn.replay.ROUTE_DISABLED_STATE
import com.shlok.ezer.core.learn.replay.ReplayOutcome
import com.shlok.ezer.core.learn.replay.Replayer
import com.shlok.ezer.core.learn.replay.Route
import com.shlok.ezer.core.learn.replay.RouteMatcher
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.prompt.Feedback
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.screen.observation.tag
import com.shlok.ezer.core.tool.ToolDispatcher
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private val REPLAY_SOURCE: String get() = Feedback["replay_source"]
private val REPLAY_SCREEN_HEADER: String get() = Feedback["replay_screen_header"]
private val REPLAY_NO_SCREEN: String get() = Feedback["replay_no_screen"]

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

    
    private val dumpTool: String get() = tools.index.nameOf(Verb.ListElements, tools.surface)!!

    
    suspend fun run(task: String, history: MutableList<Message>, executor: ActionExecutor, ctx: ContextBuilder, track: StepTrack): Place? {
        val choice = try {
            withContext(Dispatchers.IO) { routes.choose(task) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return null
        val total = choice.route.steps.size
        val graph = choice.route.packages.firstOrNull()?.let { pkg -> screenMaps?.load(pkg) }
        var running = TaskState.Running(0, REPLAY_NOTE, progress = RunProgress.Replay(1, total))
        show(running)
        val replayer = Replayer(
            tools, executor, gate = gate,
            sink = object : RunSink {
                override fun event(e: RunEvent) {
                    emit(e)
                    if (e is RunEvent.Replay && e.matched && e.step < e.total) {
                        running = running.copy(progress = RunProgress.Replay(e.step + 1, e.total))
                        show(running)
                    }
                }
                override fun media(mediaId: Int, png: ByteArray) = Unit
            },
            clock = clock,
            graph = graph,
        )
        val out = replayer.run(choice)
        replayed = choice.route to out
        var disabledNow = false
        update(choice.route.id) { r ->
            when (out) {
                is ReplayOutcome.Diverged -> {
                    if (out.blocked) {
                        val blocked = if (r.blockedStep == out.done) r.consecutiveBlocked + 1 else 1
                        val off = blocked >= ROUTE_BLOCKED_TO_DISABLE
                        disabledNow = !r.disabled && off
                        r.copy(consecutiveBlocked = blocked, blockedStep = out.done, disabled = r.disabled || off, lastUsedMs = clock())
                    } else {
                        val misses = if (r.missStep == out.done) r.consecutiveMisses + 1 else 1
                        disabledNow = !r.disabled && misses >= ROUTE_MISSES_TO_DISABLE
                        r.copy(consecutiveMisses = misses, missStep = out.done, consecutiveBlocked = 0, blockedStep = null,
                            disabled = r.disabled || misses >= ROUTE_MISSES_TO_DISABLE, lastUsedMs = clock())
                    }
                }
                else -> r.copy(consecutiveBlocked = 0, blockedStep = null, lastUsedMs = clock())
            }
        }
        if (disabledNow) emit(RunEvent.State(clock(), ROUTE_DISABLED_STATE, choice.route.id))
        val steps = choice.route.steps
        val doneLines = steps.take(out.done).mapIndexed { i, st -> "${i + 1}. ${Replayer.describe(st, choice.slots)}" }.joinToString("\n")
        val head = when (out) {
            is ReplayOutcome.Completed -> Feedback.format("replay.completed", "total" to steps.size, "steps" to doneLines)
            is ReplayOutcome.Diverged -> {
                val error = out.error?.let { Feedback.format("replay.error_code", "code" to it) }.orEmpty()
                val next = if (out.executed) Feedback.format("replay.diverged_executed", "step" to (out.done + 1), "expected" to out.expected, "seen" to out.seen, "error" to error)
                else Feedback.format("replay.diverged_skipped", "step" to (out.done + 1), "expected" to out.expected, "seen" to out.seen, "error" to error)
                val map = out.screenMap?.let { Feedback.format("replay.screen_map", "map" to it) }.orEmpty()
                Feedback.format("replay.progress", "done" to out.done, "total" to steps.size, "steps" to doneLines.ifEmpty { Feedback["replay.no_steps"] }, "next" to (next + map))
            }
            is ReplayOutcome.StoppedForConfirmation -> Feedback.format("replay.progress", "done" to out.done, "total" to steps.size, "steps" to doneLines.ifEmpty { Feedback["replay.no_steps"] },
                "next" to Feedback.format("replay.stopped", "step" to (out.done + 1), "action" to Replayer.describe(steps[out.done], choice.slots)))
        }
        val looked = try {
            tools.executeRead(Part.ToolCall("replay_handback", dumpTool, "{}"), 0).takeIf { it.content["ok"] == JsonPrimitive(true) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        val read = looked?.content
        if (read != null) {
            val id = "replay_handback"
            history += Message(Role.Assistant, listOf(Part.Text(Feedback.format("replay.handback", "head" to head, "note" to REPLAY_SCREEN_HEADER)), Part.ToolCall(id, dumpTool, "{}")), Author.Ezer)
            history += Message(Role.Tool, listOf(Part.ToolResult(id, read.toString(), isError = false, looked?.observations.orEmpty().map { it.tag })), Author.Ezer)
            tools.imageNow()?.let { (png, shotId) -> history += Message(Role.User, listOf(Part.Text(Feedback["action_frame_note"]), tools.modelImage(png, shotId)), Author.Ezer) }
        } else {
            history += ctx.notice(REPLAY_SOURCE, Feedback.format("replay.handback", "head" to head, "note" to REPLAY_NO_SCREEN))
        }
        track.markRecovery()
        return looked?.place
    }

    
    suspend fun noteResult(end: TaskState, outcome: RunOutcome) {
        val (route, out) = replayed ?: return
        if (out !is ReplayOutcome.Completed || !LearnGate.done(end, outcome)) return
        update(route.id) { it.copy(successes = it.successes + 1, consecutiveMisses = 0, missStep = null, consecutiveBlocked = 0, blockedStep = null) }
    }

    private suspend fun update(id: String, change: (Route) -> Route) {
        val store = routes.store
        try {
            withContext(Dispatchers.IO) { store.update(id, change) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
        }
    }

    companion object {
        
        const val REPLAY_NOTE = "Following the previous approach"
        
        const val ROUTE_MISSES_TO_DISABLE = 2
        
        const val ROUTE_BLOCKED_TO_DISABLE = 5
    }
}
