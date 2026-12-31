package com.shlok.ezer.core.action

import com.shlok.ezer.core.run.record.StepTiming
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.Irreversible
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import com.shlok.ezer.core.tool.Verb

/** The answer to a step of a preview: noted, not done. */
const val PREVIEWED = "previewed"

class ActionRecorder(
    private val sink: RunSink,
    private val clock: () -> Long = System::currentTimeMillis,
    private val saveScreen: ((Int, ByteArray) -> Unit)? = null,
    /** Puts the stand-ins back in place of codes and passwords. A card shows the real ones, the record never does. */
    private val hide: (String) -> String = { it },
) {
    private var shots = 0

    val savesScreens: Boolean get() = saveScreen != null

    fun now(): Long = clock()

    fun nextShot(): Int = ++shots

    fun event(e: RunEvent) {
        try {
            sink.event(e)
        } catch (x: CancellationException) {
            throw x
        } catch (x: Throwable) {
        }
    }

    private fun clean(s: String) = RunEvent.clip(Redactor.text(hide(s)))

    fun confirmation(hit: Irreversible, decision: String) =
        event(RunEvent.Confirmation(clock(), hit.action.name, clean(hit.matched), null, null, decision))

    fun previewed(tool: String, would: ConfirmationRequest) {
        event(RunEvent.Confirmation(clock(), would.action.name, clean(would.target).ifEmpty { null },
            clean(would.content), would.amount?.let(::clean), PREVIEWED, tool))
    }

    
    var lastChangeMark: Int? = null
        private set

    fun noteChange(ledgerMark: Int) { lastChangeMark = ledgerMark }

    
    var outwardActs = 0
        private set

    fun approval(origin: Origin, tool: String, hit: Irreversible, risk: Risk, decision: String) {
        if (decision == "allowed" && risk.level.outward) outwardActs++
        event(RunEvent.Approval(clock(), origin.step, origin.policy.source, tool, hit.action.name, clean(hit.matched),
            risk.level.name, risk.payment, decision))
    }

    
    fun result(
        step: Int, tool: String, verb: Verb?, content: JsonObject, extra: JsonObject, changed: Boolean?, shotId: Int?, durationMs: Long,
        source: String, callId: String, waitMs: Long = 0, timing: StepTiming? = null,
    ) {
        val shown = if (verb == Verb.AskUser && content.containsKey("answer")) JsonObject(content + ("answer" to JsonPrimitive(HIDDEN_ANSWER))) else content
        val recorded = Redactor.result(verb, shown).let { if (extra.isEmpty()) it else JsonObject(it + extra) }
        event(RunEvent.ToolResult(clock(), step, tool, RunEvent.clipResult(Redactor.text(recorded.toString())), changed, shotId, durationMs,
            waitMs = waitMs, source = source, callId = callId, timing = timing?.takeIf { it.any }))
    }

    
    fun saveFrame(png: ByteArray): Int? {
        val save = saveScreen ?: return null
        val id = nextShot()
        try {
            save(id, png)
        } catch (x: CancellationException) {
            throw x
        } catch (x: Throwable) {
        }
        return id
    }

    private companion object {
        const val HIDDEN_ANSWER = "(user's answer, not recorded)"
    }
}
