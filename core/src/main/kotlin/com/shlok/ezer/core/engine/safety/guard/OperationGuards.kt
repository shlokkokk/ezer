package com.shlok.ezer.core.engine.safety.guard

import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.safety.guard.GuardCode
import com.shlok.ezer.core.safety.guard.GuardVerdict
import com.shlok.ezer.core.safety.guard.Severity
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Reads that belong together. What was read counts until the page changes. */
class GuardScope(val canStop: Boolean) {
    private val seen = HashSet<Long>()
    private var page = 0
    internal val rereads = Climb { GuardRules.REREAD_LADDER }

    internal fun on(page: Int): GuardScope {
        if (page != this.page) {
            this.page = page
            seen.clear()
            rereads.reset()
        }
        return this
    }

    internal fun isNew(fingerprint: Long) = seen.add(fingerprint)
}

/** A count and the rung of its ladder that was announced last. */
internal class Climb(private val ladder: () -> List<Int>) {
    var count = 0
        private set
    private var announced = 0

    fun reset() { count = 0; announced = 0 }
    fun add() { count++ }
    fun set(value: Int) { count = value }

    fun rung(canStop: Boolean = true): Severity? = GuardRules.climb(count, ladder(), announced, canStop)?.let { announced = it.threshold; it.severity }
}

/**
 * Notices when a task goes in circles: steps without an effect, screens that come back, the same page read again and again, one failure
 * after the other. First the model is told, with other ways to go on. In the end [stop] is set.
 */
class OperationGuards(private val stepBudget: Int? = null) {
    private class Frame(val id: String, val hash: Long)

    private var frame: Frame? = null
    private var page = 0

    /** Whether something was done since the last frame, and whether somebody already said what came of it. */
    private var acted = false
    private var judged = false

    private val idle = Climb { GuardRules.NO_EFFECT_LADDER }
    /** Of those, taps that the list of elements cannot show anything about. Two are enough. */
    private var idleBlind = 0

    private val trail = ArrayDeque<Long>()
    private val visits = HashMap<Long, Climb>()
    private val circling = Climb { GuardRules.cycleLadder(stepBudget) }
    private val nothingNew = Climb { GuardRules.noNewStateLadder(stepBudget) }

    private val pageReads = GuardScope(canStop = true)
    private val everRead = HashSet<Long>()

    private var failed = 0
    private var failedForGood = 0
    private val failures = ArrayDeque<JsonObject>()

    var stop: GuardVerdict? = null
        private set
    var progressVersion: Long = 0
        private set
    val unchangedFrames: Int get() = idle.count

    fun noteAction() {
        acted = true
        judged = false
        nothingNew.add()
    }

    /** What a step says about its own effect. */
    fun effect(kind: String, treeBlind: Boolean = false): List<GuardVerdict> {
        judged = true
        if (kind != NO_EFFECT) {
            hadEffect()
            return emptyList()
        }
        if (treeBlind) idleBlind++
        return withoutEffect()
    }

    /** A screen the task has got to. */
    fun frame(id: String, hash: Long): List<GuardVerdict> {
        val before = frame
        if (before?.id == id) return emptyList()
        frame = Frame(id, hash)
        val moved = before?.hash != hash
        val out = ArrayList<GuardVerdict>()
        if (moved) {
            pageChanged()
            trail += hash
            if (trail.size > TRAIL) trail.removeFirst()
            val circle = GuardRules.cycle(trail)
            val visit = visits[hash]
            if (visit == null) {
                visits[hash] = Climb { GuardRules.sameStateLadder(stepBudget) }.apply { add() }
                progress()
            } else {
                visit.add()
                // Going round in a circle has a notice of its own.
                if (circle == null) out += notice(GuardCode.SameState, visit.rung(), visit.count) { put("visits", visit.count) }
            }
            if (circle == null) circling.reset() else {
                circling.set(circle.rounds)
                out += notice(GuardCode.StateCycle, circling.rung(), circle.rounds, circle = circle.period) { put("states", circle.period); put("rounds", circle.rounds) }
            }
        }
        if (acted) {
            if (!judged) if (moved) hadEffect() else out += withoutEffect()
            out += notice(GuardCode.NoNewState, nothingNew.rung(canStop = false), nothingNew.count) { put("actions", nothingNew.count) }
        }
        acted = false
        judged = false
        return out
    }

    /** A read. [fresh]: it brought something this [window] had not seen. */
    fun read(tool: String, fresh: Boolean, window: GuardScope = pageReads, fingerprint: Long? = null): List<GuardVerdict> {
        if (fresh) {
            if (fingerprint == null || everRead.add(fingerprint)) progress()
            return emptyList()
        }
        val again = window.on(page).rereads.apply { add() }
        return notice(GuardCode.ReadLoop, again.rung(window.canStop), again.count) { put("tool", tool); put("rereadsOfUnchangedPage", again.count) }
    }

    fun firstSeen(fingerprint: Long, window: GuardScope = pageReads): Boolean = window.on(page).isNew(fingerprint)

    fun pageChanged() { page++ }

    /** How a tool ended. [neutral]: it says nothing about whether the task gets on. */
    fun result(tool: String, content: JsonObject, neutral: Boolean = false): List<GuardVerdict> {
        fun flag(name: String) = (content[name] as? JsonPrimitive)?.booleanOrNull
        if (neutral || flag("ok") != false || flag("counts_as_failure") == false) {
            failed = 0
            failedForGood = 0
            return emptyList()
        }
        val recoverable = flag("recoverable") != false
        failed++
        if (!recoverable) failedForGood++
        failures += buildJsonObject {
            put("tool", tool)
            put("recoverable", recoverable)
            (content["error"] as? JsonPrimitive)?.takeIf { it.isString }?.let { put("error", it.content) }
        }
        if (failures.size > RECENT) failures.removeFirst()
        return notice(GuardCode.TooManyFailures, GuardRules.failures(failed, failedForGood), failed, waysOut = failed >= GuardRules.FAILURE_WAYS_OUT || failedForGood > 0) {
            put("consecutive", failed)
            put("unrecoverable", failedForGood)
            put("recent", JsonArray(failures.toList()))
        }
    }

    private fun hadEffect() {
        idle.reset()
        idleBlind = 0
    }

    private fun withoutEffect(): List<GuardVerdict> {
        idle.add()
        if (idleBlind < BLIND) return notice(GuardCode.NoProgress, idle.rung(), idle.count) { put("unchanged", idle.count) }
        return notice(GuardCode.NoProgress, if (idle.count > BLIND) Severity.Stop else Severity.Warn, idle.count) {
            put("unchanged", idle.count); put("treeBlind", true); put("treeBlindActions", idleBlind)
        }
    }

    /** Something new: what counted against the steps before is forgotten. A circle or too many failures stay what they are. */
    private fun progress() {
        progressVersion++
        hadEffect()
        nothingNew.reset()
        if (stop?.code == GuardCode.NoProgress || stop?.code == GuardCode.ReadLoop) stop = null
    }

    private fun notice(
        code: GuardCode, severity: Severity?, count: Int, waysOut: Boolean = true, circle: Int? = null, evidence: JsonObjectBuilder.() -> Unit,
    ): List<GuardVerdict> {
        severity ?: return emptyList()
        val words = if (severity == Severity.Stop) null else listOfNotNull(
            Feedback.format("guard.${code.wire}", *listOfNotNull("count" to count, circle?.let { "states" to it }).toTypedArray()), if (waysOut) Feedback["guard.ways_out"] else null,
        ).joinToString(" ")
        val verdict = GuardVerdict(code, severity, buildJsonObject(evidence), words)
        if (severity == Severity.Stop) stop = verdict
        return listOf(verdict)
    }

    private companion object {
        const val NO_EFFECT = "no_effect"
        const val TRAIL = 64
        const val RECENT = 5
        const val BLIND = 2
    }
}
