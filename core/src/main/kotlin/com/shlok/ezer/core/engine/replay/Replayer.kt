package com.shlok.ezer.core.engine.replay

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
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.safety.gate.ScreenRecoveryRequired
import com.shlok.ezer.core.safety.gate.TargetAppRestoreFailed
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.tool.ToolDispatcher
import com.shlok.ezer.core.tool.Verb
import kotlin.math.hypot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

sealed interface ReplayOutcome {
    val done: Int

    data class Completed(override val done: Int) : ReplayOutcome

    data class Diverged(
        override val done: Int,
        val expected: String,
        val seen: String,
        val executed: Boolean = false,
        val error: String? = null,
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
        val route = choice.route
        val total = route.steps.size
        val index = tools.index

        for (i in 0 until total) {
            val step = route.steps[i]
            val toolInfo = index[step.tool]
            if (toolInfo == null || !toolInfo.routable) {
                return diverge(route.id, i, total, step, choice.slots, "tool not routable", null, executed = false)
            }

            try {
                gate()
            } catch (e: CancellationException) {
                throw e
            } catch (_: ScreenRecoveryRequired) {
                return diverge(route.id, i, total, step, choice.slots, "screen recovery required", null, executed = false, blocked = true)
            } catch (_: TargetAppRestoreFailed) {
                return diverge(route.id, i, total, step, choice.slots, "target app restore failed", null, executed = false, blocked = true)
            }

            var snap = read()
            if (snap == null) {
                return diverge(route.id, i, total, step, choice.slots, "screen unavailable", null, executed = false, blocked = true)
            }
            if (snap.changedDuringRead) {
                delay(SETTLE_MS)
                snap = read()
                if (snap == null) {
                    return diverge(route.id, i, total, step, choice.slots, "screen unavailable", null, executed = false, blocked = true)
                }
            }

            // Never act if screen changed during read or is protected.
            if (snap.protected) {
                return diverge(route.id, i, total, step, choice.slots, "protected page", snap, executed = false)
            }
            if (step.before.packageName != null && snap.packageName != step.before.packageName) {
                return diverge(route.id, i, total, step, choice.slots, "wrong foreground app", snap, executed = false)
            }
            if (!anchored(snap, step)) {
                return diverge(
                    route.id,
                    i,
                    total,
                    step,
                    choice.slots,
                    "before anchors missing",
                    snap,
                    executed = false,
                    blocked = snap.changedDuringRead,
                )
            }

            val resolvedTarget = if (step.target != null) {
                if (snap.changedDuringRead) {
                    return diverge(route.id, i, total, step, choice.slots, "screen changed during read", snap, executed = false, blocked = true)
                }
                val el = find(snap, step.target, choice.slots)
                if (el == null) {
                    return diverge(
                        route.id,
                        i,
                        total,
                        step,
                        choice.slots,
                        "target not uniquely found",
                        snap,
                        executed = false,
                        blocked = snap.changedDuringRead,
                    )
                }
                el
            } else {
                null
            }

            val verb = index.verb(step.tool)
            if (verb == Verb.Tap && resolvedTarget == null) {
                return diverge(route.id, i, total, step, choice.slots, "missing tap target", snap, executed = false)
            }

            val args = buildArgs(step, choice.slots, snap, resolvedTarget)
                ?: return diverge(route.id, i, total, step, choice.slots, "unresolved arguments", snap, executed = false)

            if (verb == Verb.OpenLink) {
                val action = stringArg(args, "action")
                val uri = stringArg(args, "uri")
                val pkg = stringArg(args, "package") ?: stringArg(args, "packageName")
                if (!tools.linkAllowed(action, uri, pkg)) {
                    return diverge(route.id, i, total, step, choice.slots, "link not allowed", snap, executed = false)
                }
            }

            val call = Part.ToolCall(
                id = "replay-${++seq}",
                name = step.tool,
                argsJson = args.toString(),
            )
            val outcome = executor.run(call, Origin.Replay)
            when (outcome) {
                is ActionOutcome.Refused -> {
                    when (outcome.code) {
                        "confirmation_required", "confirmation_mismatch" -> return ReplayOutcome.StoppedForConfirmation(i)
                        ManualControl.CHANGED -> {
                            return diverge(route.id, i, total, step, choice.slots, outcome.code, snap, executed = false, error = outcome.code, blocked = true)
                        }
                        else -> {
                            val blocked = outcome.code in BLOCKED_BEFORE
                            val executed = outcome.code !in NOT_EXECUTED
                            return diverge(route.id, i, total, step, choice.slots, outcome.code, snap, executed = executed, error = outcome.code, blocked = blocked)
                        }
                    }
                }
                is ActionOutcome.Cancelled -> {
                    return diverge(route.id, i, total, step, choice.slots, "cancelled", snap, executed = false, blocked = true)
                }
                is ActionOutcome.Ran -> {
                    val content = outcome.content
                    val ok = (content["ok"] as? JsonPrimitive)?.booleanOrNull == true
                    val err = stringArg(content, "error")
                    if (!ok || err != null) {
                        val executed = err == null || err !in NOT_EXECUTED
                        val blocked = err != null && err in BLOCKED_BEFORE
                        return diverge(route.id, i, total, step, choice.slots, err ?: "action failed", outcome.seen ?: snap, executed = executed, error = err, blocked = blocked)
                    }

                    val fresh = outcome.seen ?: read()
                    val changed = content["changed"] == JsonPrimitive(true) ||
                        content["verification"] == JsonPrimitive("match") ||
                        effectiveWrite(verb, content) ||
                        (fresh != null && step.after.texts.isNotEmpty() && afterVisible(fresh, step))
                    if (!changed) {
                        return diverge(route.id, i, total, step, choice.slots, "no screen change", fresh ?: snap, executed = true)
                    }

                    if (graph != null && step.after.texts.isNotEmpty() && fresh != null) {
                        val expectedNode = ScreenRecognizer.identify(step.after.texts.toSet(), graph.nodes())?.id
                        if (expectedNode != null) {
                            var landed = ScreenRecognizer.identify(RouteAnchors.texts(fresh).toSet(), graph.nodes())?.id
                            var latest = fresh
                            if (landed != expectedNode) {
                                val retry = read()
                                if (retry != null) {
                                    latest = retry
                                    landed = ScreenRecognizer.identify(RouteAnchors.texts(retry).toSet(), graph.nodes())?.id
                                }
                            }
                            if (landed != expectedNode) {
                                val mapText = ScreenMapRender.renderMapFor(graph, RouteAnchors.texts(latest).toSet())
                                return diverge(
                                    route.id,
                                    i,
                                    total,
                                    step,
                                    choice.slots,
                                    "unexpected screen",
                                    latest,
                                    executed = true,
                                    screenMap = mapText,
                                )
                            }
                        }
                    }

                    emit(
                        RunEvent.Replay(
                            atMs = clock(),
                            routeId = route.id,
                            step = i + 1,
                            total = total,
                            matched = true,
                            detail = Redactor.text(describe(step, choice.slots)),
                        ),
                    )
                }
            }
        }
        return ReplayOutcome.Completed(total)
    }

    private suspend fun read(): ScreenSnapshot? = try {
        tools.interfaces.peek()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun anchored(s: ScreenSnapshot, step: RouteStep): Boolean {
        val required = minOf(2, step.before.texts.size)
        if (required == 0) return true
        val names = s.elements.map { it.name.trim() }.toSet()
        return step.before.texts.count { it in names } >= required
    }

    private fun afterVisible(s: ScreenSnapshot, step: RouteStep): Boolean {
        val names = s.elements.map { it.name.trim() }.toSet()
        return step.after.texts.any { it in names }
    }

    private fun find(s: ScreenSnapshot, selector: Selector, slots: List<String>): UiElement? {
        val targetName = if (selector.name.isEmpty()) "" else fill(selector.name, slots).trim()
        val exact = s.elements.filter { el ->
            el.role == selector.role &&
                el.resourceId == selector.resourceId &&
                (targetName.isEmpty() || el.name.trim() == targetName)
        }
        if (exact.size == 1) return exact.single()
        if (selector.uniqueAtRecord || exact.size > 1) return null

        if (selector.bounds.size == 4) {
            val cx = (selector.bounds[0] + selector.bounds[2]) / 2.0
            val cy = (selector.bounds[1] + selector.bounds[3]) / 2.0
            val ordinalNear = s.elements
                .filter { it.role == selector.role && it.resourceId == selector.resourceId }
                .getOrNull(selector.ordinal)
            if (ordinalNear != null && hypot(ordinalNear.centerX - cx, ordinalNear.centerY - cy) <= NEAR) {
                val competitors = s.elements.count { el ->
                    el.role == selector.role &&
                        el.resourceId == selector.resourceId &&
                        hypot(el.centerX - cx, el.centerY - cy) <= NEAR
                }
                if (competitors == 1) return ordinalNear
            }
        }
        return null
    }

    private fun buildArgs(step: RouteStep, slots: List<String>, snap: ScreenSnapshot, target: UiElement?): JsonObject? {
        val raw = try {
            Json.parseToJsonElement(step.argsJson) as? JsonObject
        } catch (_: SerializationException) {
            return null
        } ?: return null

        val out = LinkedHashMap<String, JsonElement>()
        for ((k, v) in raw) {
            if (k == "ref" || k == "snapshotId" || k == "target") continue
            if (v is JsonPrimitive && v.isString) {
                val filled = fill(v.content, slots)
                if (SLOT.containsMatchIn(filled)) return null
                out[k] = JsonPrimitive(filled)
            } else {
                if (SLOT.containsMatchIn(v.toString())) return null
                out[k] = v
            }
        }
        if (target != null) {
            out["ref"] = JsonPrimitive(target.ref)
            out["snapshotId"] = JsonPrimitive(snap.snapshotId)
        }
        return JsonObject(out)
    }

    private fun diverge(
        routeId: String,
        done: Int,
        total: Int,
        step: RouteStep,
        slots: List<String>,
        why: String,
        seen: ScreenSnapshot?,
        executed: Boolean,
        error: String? = null,
        screenMap: String? = null,
        blocked: Boolean = false,
    ): ReplayOutcome.Diverged {
        emit(
            RunEvent.Replay(
                atMs = clock(),
                routeId = routeId,
                step = done + 1,
                total = total,
                matched = false,
                detail = Redactor.text(why),
            ),
        )
        val seenText = when {
            seen == null -> "no screen"
            seen.protected -> PROTECTED_SEEN
            else -> {
                val app = seen.packageName ?: "unknown app"
                val names = seen.elements.map { it.name.trim() }.filter { it.isNotEmpty() }.distinct().take(8)
                Redactor.text("$app: ${names.joinToString(", ")}")
            }
        }
        return ReplayOutcome.Diverged(
            done = done,
            expected = "${describe(step, slots)} ($why)",
            seen = seenText,
            executed = executed,
            error = error,
            screenMap = screenMap,
            blocked = blocked,
        )
    }

    private fun emit(e: RunEvent) {
        sink.event(e)
    }

    private fun stringArg(obj: JsonObject, key: String): String? =
        (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    companion object {
        private const val SETTLE_MS = 1_500L
        private const val NEAR = 150.0
        private const val PROTECTED_SEEN = "a protected page"
        private val SLOT = Regex("\\{(\\d+)\\}")

        private val NOT_EXECUTED = setOf(
            "invalid_arguments",
            "unknown_tool",
            "invalid_link",
            "link_unresolved",
            "ref_expired",
            "app_in_use_by_other_task",
            "app_wait_would_deadlock",
            "app_wait_timed_out",
            "app_in_use_by_user",
            "app_not_found",
            "no_app_open",
            "confirmation_required",
            "batch_stopped",
            SKIPPED_FOR_NEW_MESSAGE,
        )

        private val BLOCKED_BEFORE = setOf(
            "app_in_use_by_user",
            "app_in_use_by_other_task",
            "app_wait_would_deadlock",
            "app_wait_timed_out",
            SKIPPED_FOR_NEW_MESSAGE,
        )

        internal fun fill(text: String, slots: List<String>): String {
            return SLOT.replace(text) { m ->
                val idx = m.groupValues[1].toIntOrNull()?.minus(1)
                if (idx != null && idx in slots.indices) slots[idx] else m.value
            }
        }

        fun describe(step: RouteStep, slots: List<String>): String {
            val target = step.target?.name?.takeIf { it.isNotEmpty() }?.let { " \"${fill(it, slots)}\"" } ?: ""
            return "${step.tool}$target"
        }
    }
}
