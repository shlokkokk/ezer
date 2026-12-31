package com.shlok.ezer.core.engine.replay

import com.shlok.ezer.core.engine.action.ActionExecutor
import com.shlok.ezer.core.engine.action.ActionOutcome
import com.shlok.ezer.core.engine.action.Happened
import com.shlok.ezer.core.engine.action.Origin
import com.shlok.ezer.core.engine.action.Refusals
import com.shlok.ezer.core.engine.run.ManualControl
import com.shlok.ezer.core.engine.run.SKIPPED_FOR_NEW_MESSAGE
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.engine.screen.map.ScreenGraph
import com.shlok.ezer.core.engine.screen.map.ScreenMapRender
import com.shlok.ezer.core.engine.screen.map.ScreenRecognizer
import com.shlok.ezer.core.engine.screen.session.interfaces
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.learn.replay.RouteStep
import com.shlok.ezer.core.learn.replay.Selector
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.engine.net.jsonObjectOrNull
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.safety.gate.ScreenRecoveryRequired
import com.shlok.ezer.core.safety.gate.TargetAppRestoreFailed
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.hypot

/** How far a way was gone. */
sealed interface ReplayOutcome {
    val done: Int

    data class Completed(override val done: Int) : ReplayOutcome

    /**
     * It is not the way any more. [executed]: whether the step it ended at was still made. [blocked]: something was
     * in between that says nothing about the way. [screenMap]: where it ended, when it was somewhere else.
     */
    data class Diverged(
        override val done: Int, val expected: String, val seen: String, val executed: Boolean = false, val error: String? = null,
        val screenMap: String? = null, val blocked: Boolean = false,
    ) : ReplayOutcome

    /** The next step needs a yes that only the model can ask for. */
    data class StoppedForConfirmation(override val done: Int) : ReplayOutcome
}

/** Goes a way step by step. Before each one the page has to be the right one, and after each one something has to have happened. Otherwise it ends there. */
class Replayer(
    private val tools: ToolDispatcher,
    private val executor: ActionExecutor,
    /** Waits until the phone is unlocked and the right app is in front. */
    private val gate: suspend () -> Unit,
    private val sink: RunSink,
    private val clock: () -> Long = System::currentTimeMillis,
    private val graph: ScreenGraph? = null,
) {
    /** The steps end here. [error]: a code, when there is one. */
    private class End(
        val why: String, val seen: String = "", val executed: Boolean = false, val error: String? = null, val map: String? = null, val blocked: Boolean = false, val asks: Boolean = false,
    )

    private var calls = 0

    suspend fun run(choice: RouteChoice): ReplayOutcome {
        val steps = choice.route.steps
        for ((i, step) in steps.withIndex()) {
            fun note(matched: Boolean, detail: String) = note(RunEvent.Replay(clock(), choice.route.id, i + 1, steps.size, matched, Redactor.text(detail)))
            val end = Going(step, choice.slots).go()
            if (end == null) { note(true, describe(step, choice.slots)); continue }
            note(false, end.why)
            if (end.asks) return ReplayOutcome.StoppedForConfirmation(i)
            return ReplayOutcome.Diverged(i, "${describe(step, choice.slots)} (${end.why})", end.seen, end.executed, end.error, end.map, end.blocked)
        }
        return ReplayOutcome.Completed(steps.size)
    }

    /** One step. */
    private inner class Going(private val step: RouteStep, private val values: List<String>) {
        suspend fun go(): End? {
            val verb = tools.index[step.tool]?.takeIf { it.routable }?.verb ?: return End("not a replayable action")
            ready()?.let { return it }
            var screen = read() ?: return UNREADABLE
            if (screen.changedDuringRead && differs(screen) != null) {
                tools.settle(SETTLE_MS)
                screen = read() ?: return UNREADABLE
            }
            if (screen.protected) return End("the page is protected", PROTECTED)
            differs(screen)?.let { return it }
            val seen = summary(screen)
            val args = arguments() ?: return End("the slots in the arguments cannot be filled", seen)
            val target = target(screen)
            if (verb == Verb.Tap && target == null) return End("the tap has no target to check", seen)
            if (verb == Verb.OpenLink && !tools.linkAllowed(args.words("action"), args.words("uri"), args.words("package"))) return End("the link is no longer in the reference material", seen)
            val aimed = if (target == null) args else JsonObject(args + mapOf("ref" to JsonPrimitive(target.ref), "snapshotId" to JsonPrimitive(screen.snapshotId)))
            return when (val made = executor.run(Part.ToolCall("replay-${++calls}", step.tool, aimed.toString()), Origin.Replay)) {
                is ActionOutcome.Ran -> landed(verb, made, seen)
                is ActionOutcome.Refused -> refused(made, seen)
                is ActionOutcome.Cancelled -> End("cancelled", seen, blocked = true)
            }
        }

        private suspend fun ready(): End? = try {
            gate()
            null
        } catch (e: ScreenRecoveryRequired) {
            End("screen changed during lock; read the current state before continuing", blocked = true)
        } catch (e: TargetAppRestoreFailed) {
            End("could not restore the target app", e.message.orEmpty(), error = TargetAppRestoreFailed.CODE, blocked = true)
        }

        /** Why [screen] is not where this step starts, if so. A page that was still loading is no proof against the way. */
        private fun differs(screen: ScreenSnapshot): End? {
            val app = step.before.packageName
            return when {
                app != null && screen.packageName != app -> End("the foreground app is not $app", summary(screen))
                !looksKnown(screen) -> End("the page before the action does not match", summary(screen), blocked = screen.changedDuringRead)
                step.target != null && target(screen) == null -> End("the target element is not unique or not found", summary(screen), blocked = screen.changedDuringRead)
                else -> null
            }
        }

        /** Two of the words that were there, as one may be gone by now. */
        private fun looksKnown(screen: ScreenSnapshot): Boolean {
            val names = names(screen)
            return step.before.texts.count { it in names } >= minOf(2, step.before.texts.size)
        }

        private fun target(screen: ScreenSnapshot): UiElement? = step.target?.let { find(screen, it) }

        /** The only one like it. If there always were several, the one with the same number, when it is about where it was and no other one is. */
        private fun find(screen: ScreenSnapshot, wanted: Selector): UiElement? {
            val name = Slots.fill(wanted.name, values)?.trim() ?: return null
            val alike = screen.elements.filter { it.role == wanted.role && it.resourceId == wanted.resourceId && (name.isEmpty() || it.name.trim() == name) }
            if (alike.size == 1) return alike.single()
            if (wanted.uniqueAtRecord) return null
            fun near(e: UiElement) = distance(e.bounds, wanted.bounds)?.let { it <= NEAR } == true
            return alike.getOrNull(wanted.ordinal)?.takeIf { near(it) && alike.count(::near) == 1 }
        }

        private fun arguments(): JsonObject? {
            val given = Json.jsonObjectOrNull(step.argsJson) ?: return null
            return JsonObject(given.filterKeys { it != "ref" && it != "snapshotId" && it != "target" }.mapValues { (_, value) ->
                if (value is JsonPrimitive && value.isString) JsonPrimitive(Slots.fill(value.content, values) ?: return null)
                else value.takeUnless { Slots.isIn(it.toString()) } ?: return null
            })
        }

        private fun refused(out: ActionOutcome.Refused, seen: String): End = when (out.code) {
            Refusals.GUARD -> End("the action guard stopped the task", seen)
            Refusals.REQUIRED, Refusals.MISMATCH -> End("irreversible action, handed back to the model for confirmation", asks = true)
            Refusals.NAMELESS -> End("cannot tell which element the tap would hit", seen)
            Refusals.OWN_APP -> End("it acts on Ezer itself", seen)
            Refusals.UNAVAILABLE -> End("this run cannot get approval for a payment step", seen, error = out.code)
            ManualControl.CHANGED -> End("the user took over the screen", seen, error = out.code, blocked = true)
            else -> End("the action was refused", seen, executed = out.happened != Happened.No, error = out.code)
        }

        private suspend fun landed(verb: Verb, out: ActionOutcome.Ran, before: String): End? {
            val exec = out.exec
            val screen = out.seen ?: tools.interfaces.peek()
            val seen = when { screen == null -> before; screen.protected -> PROTECTED; else -> summary(screen) }
            if (exec.outcome != null || exec.content["ok"] != JsonPrimitive(true)) {
                val error = exec.content.words("error")
                val made = exec.outcome != null || !wasNotMade(exec.content, error)
                return End("the action failed" + error?.let { ": $it" }.orEmpty(), seen, executed = made, error = error, blocked = !made && error in HELD_UP)
            }
            val arrived = tookEffect(verb, exec.content) || screen != null && step.after.texts.any { it in names(screen) }
            if (!arrived) return End("no expected change after the action", seen, executed = true)
            return elsewhere(screen, seen)
        }

        private fun wasNotMade(answer: JsonObject, error: String?) = answer[Refusals.MAYBE] == null && (error in NOT_MADE || answer[Refusals.EXECUTED] == JsonPrimitive(false))

        /** When the map of the app knows the page this step leads to, it has to be that one. A page may take a moment. */
        private suspend fun elsewhere(screen: ScreenSnapshot?, seen: String): End? {
            val map = graph ?: return null
            if (step.after.texts.isEmpty()) return null
            fun known(words: List<String>) = ScreenRecognizer.identify(words.toSet(), map.nodes())?.id
            val expected = known(step.after.texts) ?: return null
            if (screen != null && known(Landmarks.of(screen)) == expected) return null
            val now = tools.interfaces.peek()?.let { known(Landmarks.of(it)) }
            if (now == expected) return null
            return End("landed on a different screen", ScreenMapRender.renderPosition(map, now).ifEmpty { seen }, executed = true, map = ScreenMapRender.renderMap(map, now))
        }
    }

    private suspend fun read(): ScreenSnapshot? = try {
        val look = tools.index.nameOf(Verb.ListElements, tools.surface)!!
        val answer = tools.executeRead(Part.ToolCall("replay-read-${++calls}", look, "{}"), 0).content
        answer.words("snapshotId")?.let { tools.interfaces.snapshotFor(tools.declared(look), JsonObject(mapOf("snapshotId" to JsonPrimitive(it)))) }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun note(e: RunEvent) {
        try {
            sink.event(e)
        } catch (x: CancellationException) {
            throw x
        } catch (_: Exception) {
            // The way goes on without a record.
        }
    }

    companion object {
        private val UNREADABLE = End("the screen could not be read", blocked = true)
        private const val PROTECTED = "a protected page"
        private const val SETTLE_MS = 1_500L

        /** In thousandths of the screen. */
        private const val NEAR = 150.0

        /** Somebody or something else was in the way. */
        private val HELD_UP = setOf(
            "app_in_use_by_user", "app_in_use_by_other_task", "app_wait_would_deadlock", "app_wait_timed_out", SKIPPED_FOR_NEW_MESSAGE,
            "screen_changed_while_waiting", "screen_changed_during_lock", TargetAppRestoreFailed.CODE,
        )

        /** Errors from before anything was done. */
        private val NOT_MADE = HELD_UP + setOf(
            "invalid_arguments", "unknown_tool", "invalid_link", "link_unresolved", "ref_expired", "app_not_found", "no_app_open", Refusals.REQUIRED, "batch_stopped",
        )

        private fun names(screen: ScreenSnapshot) = screen.elements.map { it.name.trim() }.toSet()
        private fun summary(screen: ScreenSnapshot) = "${screen.packageName ?: "unknown app"}: " + names(screen).filter { it.isNotEmpty() }.take(8).joinToString(", ")
        private fun JsonObject.words(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

        private fun distance(a: List<Int>, b: List<Int>): Double? =
            if (a.size != 4 || b.size != 4) null else hypot((a[0] + a[2] - b[0] - b[2]) / 2.0, (a[1] + a[3] - b[1] - b[3]) / 2.0)

        /** A step in one line, for the model and the record. */
        fun describe(step: RouteStep, values: List<String>): String {
            val args = Json.jsonObjectOrNull(step.argsJson)
            fun filled(text: String?) = text?.let { Slots.fill(it, values) }
            return listOfNotNull(
                step.tool, filled(step.target?.name)?.takeIf { it.isNotEmpty() }?.let { "\"$it\"" }, filled(args?.words("text"))?.let { "type \"$it\"" },
                args?.words("package"), args?.words("direction"), args?.words("key"),
            ).joinToString(" ")
        }
    }
}

private val OPENS = setOf(Verb.LaunchApp, Verb.OpenLink)

/** Whether a step changed something. Opening an app counts unless it says that nothing changed. */
fun tookEffect(verb: Verb?, answer: JsonObject): Boolean = answer["ok"] == JsonPrimitive(true) &&
    (answer["changed"] == JsonPrimitive(true) || answer["verification"] == JsonPrimitive("match") || verb in OPENS && answer["changed"] != JsonPrimitive(false))
