package com.shlok.ezer.core.engine.safety.guard

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlin.math.abs

enum class Severity(val wire: String) { Warn("warn"), Stop("stop") }

enum class GuardCode(val wire: String) {
    NoProgress("no_progress"),
    SameState("same_state"),
    StateCycle("state_cycle"),
    NoNewState("no_new_state"),
    ReadLoop("read_loop"),
    TooManyFailures("too_many_failures"),
    SandboxLoop("sandbox_loop");

    companion object {
        private val byWire = entries.associateBy { it.wire }
        fun of(wire: String?): GuardCode? = wire?.let(byWire::get)
    }
}

data class GuardVerdict(
    val code: GuardCode,
    val severity: Severity,
    val evidence: JsonObject,
    val nudge: String? = null,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("code", code.wire)
        put("severity", severity.wire)
        put("evidence", evidence)
        nudge?.let { put("nudge", it) }
    }
}

class GuardScope(val canStop: Boolean) {
    internal val seen = HashSet<Long>()
    internal var rereads: Int = 0
    internal var warnedAt: Int = 0

    internal fun sync(limit: Int) {
        if (rereads < limit) warnedAt = 0
    }
}

fun actionSignature(tool: String, args: JsonObject): String {
    val entries = linkedMapOf<String, JsonElement>()
    for ((k, v) in args.entries) {
        when (k) {
            "reason", "startX", "startY", "endX", "endY" -> Unit
            "x", "y" -> {
                val n = (v as? JsonPrimitive)?.intOrNull
                entries[k] = if (n != null) JsonPrimitive(n / 50) else v
            }
            else -> entries[k] = v
        }
    }
    val sx = (args["startX"] as? JsonPrimitive)?.intOrNull
    val sy = (args["startY"] as? JsonPrimitive)?.intOrNull
    val ex = (args["endX"] as? JsonPrimitive)?.intOrNull
    val ey = (args["endY"] as? JsonPrimitive)?.intOrNull
    if (sx != null && sy != null && ex != null && ey != null) {
        val dir = if (abs(ex - sx) >= abs(ey - sy)) {
            if (ex >= sx) "right" else "left"
        } else {
            if (ey >= sy) "down" else "up"
        }
        entries["dir"] = JsonPrimitive(dir)
    }
    val payload = buildJsonObject {
        for (k in entries.keys.sorted()) {
            put(k, entries.getValue(k))
        }
    }
    return "$tool|$payload"
}

/**
 * Tracks loop and failure signals within a single task (section 4.7).
 * Single-task scoped; not thread-safe.
 */
class OperationGuards(private val stepBudget: Int? = null) {
    private val ownScope = GuardScope(canStop = true)
    private val seenStates = LinkedHashSet<Long>()
    private val visitCounts = HashMap<Long, Int>()
    private val trail = ArrayDeque<Long>()
    private val recentFailures = ArrayDeque<JsonObject>()

    private var noEffect = 0
    private var noEffectWarned = 0
    private var treeBlindActions = 0
    private var treeBlindWarned = 0
    private var sameStateWarned = 0
    private var cycleWarned = 0
    private var noNewStateSteps = 0
    private var noNewStateWarned = 0
    private var consecutiveFailures = 0
    private var unrecoverableFailures = 0
    private var failureWarned = 0
    private var unrecoverableWarned = 0
    private var lastFrameId: String? = null
    private var lastEffectReported = false

    var stop: GuardVerdict? = null
        private set
    var unchangedFrames: Int = 0
        private set
    var progressVersion: Long = 0L
        private set

    fun noteAction() {
        lastEffectReported = false
        noNewStateSteps++
    }

    fun effect(kind: String, treeBlind: Boolean = false): List<GuardVerdict> {
        lastEffectReported = true
        if (kind == NO_EFFECT) {
            noEffect++
            if (treeBlind) treeBlindActions++ else treeBlindActions = 0
            val out = mutableListOf<GuardVerdict>()
            if (treeBlind && treeBlindActions >= 2) {
                val ladder = listOf(2, 3)
                GuardRules.climb(treeBlindActions, ladder, treeBlindWarned, canStop = true)?.let { rung ->
                    treeBlindWarned = rung.threshold
                    val v = verdict(
                        GuardCode.NoProgress, rung.severity,
                        buildJsonObject {
                            put("unchanged", noEffect)
                            put("treeBlind", true)
                            put("treeBlindActions", treeBlindActions)
                        },
                    )
                    if (rung.severity == Severity.Stop) stop = v
                    out.add(v)
                }
            }
            if (out.isEmpty()) {
                GuardRules.climb(noEffect, GuardRules.NO_EFFECT_LADDER, noEffectWarned, canStop = true)?.let { rung ->
                    noEffectWarned = rung.threshold
                    val v = verdict(
                        GuardCode.NoProgress, rung.severity,
                        buildJsonObject { put("unchanged", noEffect) },
                    )
                    if (rung.severity == Severity.Stop) stop = v
                    out.add(v)
                }
            }
            return out
        }
        resetProgress()
        return emptyList()
    }

    fun frame(id: String, hash: Long): List<GuardVerdict> {
        if (id == lastFrameId) return emptyList()
        lastFrameId = id
        val out = mutableListOf<GuardVerdict>()
        val isNew = seenStates.add(hash)
        while (seenStates.size > TRAIL_KEEP) {
            seenStates.remove(seenStates.first())
        }
        val visits = (visitCounts[hash] ?: 0) + 1
        visitCounts[hash] = visits
        trail.addLast(hash)
        while (trail.size > TRAIL_KEEP) trail.removeFirst()

        if (isNew) {
            unchangedFrames = 0
            noNewStateSteps = 0
            noNewStateWarned = 0
            resetProgress()
            if (stop?.code == GuardCode.NoProgress || stop?.code == GuardCode.ReadLoop) {
                stop = null
            }
        } else if (!lastEffectReported) {
            unchangedFrames++
        }

        // Same-state ladder
        GuardRules.climb(visits, GuardRules.sameStateLadder(stepBudget), sameStateWarned, canStop = true)?.let { rung ->
            sameStateWarned = rung.threshold
            val v = verdict(
                GuardCode.SameState, rung.severity,
                buildJsonObject {
                    put("visits", visits)
                    put("states", seenStates.size)
                },
            )
            if (rung.severity == Severity.Stop) stop = v
            out.add(v)
        }

        // Cycle ladder
        GuardRules.cycle(trail.toList())?.let { cyc ->
            GuardRules.climb(cyc.rounds, GuardRules.cycleLadder(stepBudget), cycleWarned, canStop = true)?.let { rung ->
                cycleWarned = rung.threshold
                val v = verdict(
                    GuardCode.StateCycle, rung.severity,
                    buildJsonObject {
                        put("rounds", cyc.rounds)
                        put("states", cyc.period)
                    },
                )
                if (rung.severity == Severity.Stop) stop = v
                out.add(v)
            }
        }

        // No-new-state ladder (warn only, never stops)
        GuardRules.climb(noNewStateSteps, GuardRules.noNewStateLadder(stepBudget), noNewStateWarned, canStop = false)?.let { rung ->
            noNewStateWarned = rung.threshold
            out.add(
                verdict(
                    GuardCode.NoNewState, Severity.Warn,
                    buildJsonObject {
                        put("actions", noNewStateSteps)
                        put("states", seenStates.size)
                    },
                ),
            )
        }
        return out
    }

    fun read(
        tool: String,
        fresh: Boolean,
        window: GuardScope = ownScope,
        fingerprint: Long? = null,
    ): List<GuardVerdict> {
        val novel = fresh && (fingerprint == null || window.seen.add(fingerprint))
        if (novel) {
            window.rereads = 0
            window.warnedAt = 0
            resetProgress()
            if (stop?.code == GuardCode.ReadLoop || stop?.code == GuardCode.NoProgress) {
                stop = null
            }
            return emptyList()
        }
        window.rereads++
        val rung = GuardRules.climb(window.rereads, GuardRules.REREAD_LADDER, window.warnedAt, canStop = window.canStop)
            ?: return emptyList()
        window.warnedAt = rung.threshold
        val v = verdict(
            GuardCode.ReadLoop, rung.severity,
            buildJsonObject {
                put("tool", tool)
                put("rereadsOfUnchangedPage", window.rereads)
            },
        )
        if (rung.severity == Severity.Stop && window.canStop) stop = v
        return listOf(v)
    }

    fun firstSeen(fingerprint: Long, window: GuardScope = ownScope): Boolean =
        window.seen.add(fingerprint)

    fun pageChanged() {
        ownScope.rereads = 0
        ownScope.warnedAt = 0
        resetProgress()
        if (stop?.code == GuardCode.ReadLoop || stop?.code == GuardCode.NoProgress) {
            stop = null
        }
    }

    fun result(tool: String, content: JsonObject, neutral: Boolean = false): List<GuardVerdict> {
        val countsAsFailure = (content["counts_as_failure"] as? JsonPrimitive)?.booleanOrNull
        if (neutral || countsAsFailure == false) {
            resetFailures()
            return emptyList()
        }
        val ok = (content["ok"] as? JsonPrimitive)?.booleanOrNull
        if (ok == null || ok) {
            resetFailures()
            return emptyList()
        }
        val recoverable = (content["recoverable"] as? JsonPrimitive)?.booleanOrNull ?: true
        val error = (content["error"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        consecutiveFailures++
        if (!recoverable) unrecoverableFailures++ else unrecoverableFailures = 0

        recentFailures.addLast(
            buildJsonObject {
                put("tool", tool)
                put("recoverable", recoverable)
                put("error", error)
            },
        )
        while (recentFailures.size > RECENT_KEEP) recentFailures.removeFirst()

        val out = mutableListOf<GuardVerdict>()
        val recArray = JsonArray(recentFailures.takeLast(RECENT_SHOWN))
        GuardRules.climb(unrecoverableFailures, GuardRules.UNRECOVERABLE_LADDER, unrecoverableWarned, canStop = true)?.let { rung ->
            unrecoverableWarned = rung.threshold
            val v = verdict(
                GuardCode.TooManyFailures, rung.severity,
                buildJsonObject {
                    put("consecutive", consecutiveFailures)
                    put("unrecoverable", unrecoverableFailures)
                    put("recent", recArray)
                },
            )
            if (rung.severity == Severity.Stop) stop = v
            out.add(v)
        }
        if (out.isEmpty()) {
            GuardRules.climb(consecutiveFailures, GuardRules.FAILURE_LADDER, failureWarned, canStop = true)?.let { rung ->
                failureWarned = rung.threshold
                val v = verdict(
                    GuardCode.TooManyFailures, rung.severity,
                    buildJsonObject {
                        put("consecutive", consecutiveFailures)
                        put("unrecoverable", unrecoverableFailures)
                        put("recent", recArray)
                    },
                )
                if (rung.severity == Severity.Stop) stop = v
                out.add(v)
            }
        }
        return out
    }

    private fun resetProgress() {
        noEffect = 0
        noEffectWarned = 0
        treeBlindActions = 0
        treeBlindWarned = 0
        progressVersion++
    }

    private fun resetFailures() {
        consecutiveFailures = 0
        unrecoverableFailures = 0
        failureWarned = 0
        unrecoverableWarned = 0
    }

    private fun verdict(code: GuardCode, severity: Severity, evidence: JsonObject): GuardVerdict =
        GuardVerdict(code, severity, evidence, LEADS[code])

    companion object {
        const val NO_EFFECT: String = "no_effect"
        const val TRAIL_KEEP: Int = 64
        private const val RECENT_KEEP = 10
        private const val RECENT_SHOWN = 5

        private val LEADS: Map<GuardCode, String> = mapOf(
            GuardCode.NoProgress to "Recent actions produced no visible change; try a different approach or stop.",
            GuardCode.SameState to "You have returned to the same screen repeatedly; change strategy.",
            GuardCode.StateCycle to "You are cycling through the same few screens; break out of the loop.",
            GuardCode.NoNewState to "No new screen has appeared for several steps; check whether you are making progress.",
            GuardCode.ReadLoop to "You are re-reading an unchanged page; act on what you already have or navigate away.",
            GuardCode.TooManyFailures to "Multiple tool calls failed in a row; inspect the error before retrying.",
            GuardCode.SandboxLoop to "The same command failed repeatedly; adjust the command or stop.",
        )
    }
}
