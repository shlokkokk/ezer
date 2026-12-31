package com.shlok.ezer.core.learn.replay

import com.shlok.ezer.core.action.ActionExecutor
import com.shlok.ezer.core.action.ActionOutcome
import com.shlok.ezer.core.action.Origin
import com.shlok.ezer.core.engine.run.ManualControl
import com.shlok.ezer.core.engine.run.SKIPPED_FOR_NEW_MESSAGE
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.engine.screen.map.ScreenGraph
import com.shlok.ezer.core.engine.screen.map.ScreenMapRender
import com.shlok.ezer.core.engine.screen.map.ScreenRecognizer
import com.shlok.ezer.core.engine.screen.session.interfaces
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.net.jsonObjectOrNull
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.safety.gate.TargetAppRestoreFailed
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.tool.ToolDispatcher
import com.shlok.ezer.core.tool.Verb
import kotlin.math.hypot
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

sealed interface ReplayOutcome {
    
    val done: Int

    data class Completed(override val done: Int) : ReplayOutcome
    
    data class Diverged(
        override val done: Int, val expected: String, val seen: String, val executed: Boolean = false, val error: String? = null,
        
        val screenMap: String? = null,
        
        val blocked: Boolean = false,
    ) : ReplayOutcome
    
    data class StoppedForConfirmation(override val done: Int) : ReplayOutcome
}

class Replayer(
    private val tools: ToolDispatcher,
    private val executor: ActionExecutor,
    private val gate: suspend () -> Unit,
    private val sink: RunSink,
    private val clock: () -> Long = System::currentTimeMillis,
    
    private val graph: ScreenGraph? = null,
) {
    private var seq = 0

    suspend fun run(choice: RouteChoice): ReplayOutcome {
        val steps = choice.route.steps
        val total = steps.size
        fun event(i: Int, matched: Boolean, detail: String) =
            emit(RunEvent.Replay(clock(), choice.route.id, i + 1, total, matched, Redactor.text(detail)))

        for ((i, step) in steps.withIndex()) {
            fun diverged(why: String, seen: String, executed: Boolean = false, error: String? = null, screenMap: String? = null, blocked: Boolean = false): ReplayOutcome {
                event(i, false, why)
                return ReplayOutcome.Diverged(i, describe(step, choice.slots) + " ($why)", seen, executed, error, screenMap, blocked)
            }
            val verb = tools.index[step.tool]?.takeIf { it.routable }?.verb ?: return diverged("not a replayable action", "")
            try { gate() } catch (_: com.shlok.ezer.core.safety.gate.ScreenRecoveryRequired) {
                return diverged("screen changed during lock; read the current state before continuing", "", blocked = true)
            } catch (e: TargetAppRestoreFailed) {
                return diverged("could not restore the target app", e.message.orEmpty(), error = TargetAppRestoreFailed.CODE, blocked = true)
            }
            var snap = read() ?: return diverged("the screen could not be read", "", blocked = true)
            if (snap.changedDuringRead && !fits(snap, step, choice.slots)) {
                tools.settle(SETTLE_MS)
                snap = read() ?: return diverged("the screen could not be read", "", blocked = true)
            }
            if (snap.protected) return diverged("the page is protected", PROTECTED_SEEN)
            val seen = summary(snap)
            val loading = snap.changedDuringRead
            step.before.packageName?.let { if (snap.packageName != it) return diverged("the foreground app is not $it", seen) }
            if (!anchored(snap, step)) return diverged("the page before the action does not match", seen, blocked = loading)

            val args = build(step, choice.slots) ?: return diverged("the slots in the arguments cannot be filled", seen)
            val target = step.target?.let { sel ->
                find(snap, sel, choice.slots) ?: return diverged("the target element is not unique or not found", seen, blocked = loading)
            }
            if (verb == Verb.Tap && target == null) return diverged("the tap has no target to check", seen)
            if (verb == Verb.OpenLink) {
                fun arg(k: String) = (args[k] as? JsonPrimitive)?.contentOrNull
                if (!tools.linkAllowed(arg("action"), arg("uri"), arg("package"))) return diverged("the link is no longer in the reference material", seen)
            }
            val call = target?.let { JsonObject(args + mapOf("ref" to JsonPrimitive(it.ref), "snapshotId" to JsonPrimitive(snap.snapshotId))) } ?: args

            val id = "replay-${++seq}"
            val out = when (val o = executor.run(Part.ToolCall(id, step.tool, call.toString()), Origin.Replay)) {
                is ActionOutcome.Ran -> o
                is ActionOutcome.Refused -> when (o.code) {
                    "guard_stopped" -> return diverged("the action guard stopped the task", seen)
                    "confirmation_required", "confirmation_mismatch" -> {
                        event(i, false, "irreversible action, handed back to the model for confirmation")
                        return ReplayOutcome.StoppedForConfirmation(i)
                    }
                    "target_unresolved" -> return diverged("cannot tell which element the tap would hit", seen)
                    "own_app" -> return diverged("it acts on Ezer itself", seen)
                    "approval_unavailable" -> return diverged(
                        "this run cannot get approval for a payment step", seen,
                        error = "approval_unavailable",
                    )
                    ManualControl.CHANGED -> return diverged("the user took over the screen", seen, error = o.code, blocked = true)
                    else -> return diverged("the action was refused", seen, error = o.code)
                }
                is ActionOutcome.Cancelled -> return diverged("cancelled", seen, blocked = true)
            }
            val exec = out.exec
            val fresh = out.seen ?: tools.interfaces.peek()
            val effective = effectiveWrite(verb, exec.content)
            val now = fresh?.let { if (it.protected) PROTECTED_SEEN else summary(it) } ?: seen
            if (exec.outcome != null || exec.content["ok"] != JsonPrimitive(true)) {
                val error = (exec.content["error"] as? JsonPrimitive)?.contentOrNull
                val executed = exec.outcome != null || error !in NOT_EXECUTED
                return diverged("the action failed" + error?.let { ": $it" }.orEmpty(), now, executed = executed, error = error,
                    blocked = !executed && error in BLOCKED_BEFORE)
            }
            val shown = fresh?.elements?.map { it.name.trim() }?.toSet().orEmpty()
            val landed = exec.content["changed"] == JsonPrimitive(true) || exec.content["verification"] == JsonPrimitive("match") ||
                (effective && verb in OPENS) ||
                step.after.texts.any { it in shown }
            if (!landed) return diverged("no expected change after the action", now, executed = true)
            val g = graph
            if (g != null && step.after.texts.isNotEmpty()) {
                val expected = ScreenRecognizer.identify(step.after.texts.toSet(), g.nodes())
                if (expected != null) {
                    var landedId = fresh?.let { ScreenRecognizer.identify(RouteAnchors.texts(it).toSet(), g.nodes())?.id }
                    if (landedId != expected.id) {
                        val retry = tools.interfaces.peek()
                        landedId = retry?.let { ScreenRecognizer.identify(RouteAnchors.texts(it).toSet(), g.nodes())?.id }
                        if (landedId != expected.id) {
                            val pos = ScreenMapRender.renderPosition(g, landedId)
                            return diverged("landed on a different screen", pos.ifEmpty { now }, executed = true, screenMap = ScreenMapRender.renderMap(g, landedId))
                        }
                    }
                }
            }
            event(i, true, describe(step, choice.slots))
        }
        return ReplayOutcome.Completed(total)
    }

    
    private fun anchored(s: ScreenSnapshot, step: RouteStep): Boolean {
        val names = s.elements.map { it.name.trim() }.toSet()
        return step.before.texts.count { it in names } >= minOf(2, step.before.texts.size)
    }

    
    private fun fits(s: ScreenSnapshot, step: RouteStep, slots: List<String>): Boolean =
        (step.before.packageName == null || s.packageName == step.before.packageName) && anchored(s, step) &&
            (step.target == null || find(s, step.target, slots) != null)

    private suspend fun read(): ScreenSnapshot? = try {
        val dump = tools.index.nameOf(Verb.ListElements, tools.surface)!!
        val r = tools.executeRead(Part.ToolCall("replay-read-${++seq}", dump, "{}"), 0)
        (r.content["snapshotId"] as? JsonPrimitive)?.contentOrNull?.let { tools.interfaces.snapshotFor(tools.declared(dump), JsonObject(mapOf("snapshotId" to JsonPrimitive(it)))) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    
    private fun build(step: RouteStep, slots: List<String>): JsonObject? {
        val o = Json.jsonObjectOrNull(step.argsJson) ?: return null
        val out = mutableMapOf<String, JsonElement>()
        for ((k, v) in o) {
            if (k == "ref" || k == "snapshotId" || k == "target") continue
            out[k] = when {
                v is JsonPrimitive && v.isString -> JsonPrimitive(fill(v.content, slots) ?: return null)
                SLOT.containsMatchIn(v.toString()) -> return null
                else -> v
            }
        }
        return JsonObject(out)
    }

    
    private fun find(s: ScreenSnapshot, sel: Selector, slots: List<String>): UiElement? {
        val name = fill(sel.name, slots) ?: return null
        val same = s.elements.filter { it.role == sel.role && it.resourceId == sel.resourceId && (name.isEmpty() || it.name.trim() == name) }
        if (same.size == 1) return same.single()
        if (same.isEmpty() || sel.uniqueAtRecord || sel.bounds.size != 4) return null
        fun near(e: UiElement) = e.bounds.size == 4 && hypot(cx(e.bounds) - cx(sel.bounds), cy(e.bounds) - cy(sel.bounds)) <= NEAR
        val pick = same.getOrNull(sel.ordinal)?.takeIf(::near) ?: return null
        return pick.takeIf { same.count(::near) == 1 }
    }

    private fun cx(b: List<Int>) = (b[0] + b[2]) / 2.0
    private fun cy(b: List<Int>) = (b[1] + b[3]) / 2.0

    private fun summary(s: ScreenSnapshot): String =
        "${s.packageName ?: "unknown app"}: " + s.elements.map { it.name.trim() }.filter { it.isNotEmpty() }.distinct().take(8).joinToString(", ")

    private fun emit(e: RunEvent) {
        try { sink.event(e) } catch (x: CancellationException) { throw x } catch (x: Exception) {  }
    }

    companion object {
        
        private val NOT_EXECUTED = setOf(
            "invalid_arguments", "unknown_tool", "invalid_link", "link_unresolved", "ref_expired", "app_in_use_by_other_task",
            "app_wait_would_deadlock", "app_wait_timed_out",
            "app_in_use_by_user", "app_not_found", "no_app_open", "confirmation_required", "batch_stopped",
            SKIPPED_FOR_NEW_MESSAGE,
        )

        
        private val BLOCKED_BEFORE = setOf(
            "app_in_use_by_user", "app_in_use_by_other_task", "app_wait_would_deadlock", "app_wait_timed_out",
            SKIPPED_FOR_NEW_MESSAGE,
        )

        
        private const val SETTLE_MS = 1_500L

        
        private const val NEAR = 150.0
        private const val PROTECTED_SEEN = "a protected page"
        private val SLOT = Regex("\\{(\\d+)\\}")

        
        internal fun fill(s: String, slots: List<String>): String? {
            var bad = false
            val out = SLOT.replace(s) { m -> slots.getOrNull(m.groupValues[1].toInt() - 1) ?: run { bad = true; "" } }
            return out.takeUnless { bad }
        }

        
        fun describe(step: RouteStep, slots: List<String>): String {
            val o = Json.jsonObjectOrNull(step.argsJson)
            val what = listOfNotNull(
                step.target?.name?.let { fill(it, slots) }?.takeIf { it.isNotEmpty() }?.let { "\"$it\"" },
                (o?.get("text") as? JsonPrimitive)?.contentOrNull?.let { fill(it, slots) }?.let { "type \"$it\"" },
                (o?.get("package") as? JsonPrimitive)?.contentOrNull,
                (o?.get("direction") as? JsonPrimitive)?.contentOrNull,
                (o?.get("key") as? JsonPrimitive)?.contentOrNull,
            ).joinToString(" ")
            return if (what.isEmpty()) step.tool else "${step.tool} $what"
        }
    }
}
