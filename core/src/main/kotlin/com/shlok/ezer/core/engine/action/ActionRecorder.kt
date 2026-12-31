package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.action.Risk
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.run.record.StepTiming
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.Irreversible
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The answer to a step of a preview: noted, not done. */
const val PREVIEWED = "previewed"

/**
 * The record of what was done in one task. A real code, password or key never gets in here: a card shows the real ones, and [hide] puts the
 * stand-ins back in their place. A record that cannot be written never ends the task.
 */
class ActionRecorder(
    private val sink: RunSink,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Null when pictures are not kept. */
    private val saveScreen: ((Int, ByteArray) -> Unit)? = null,
    private val hide: (String) -> String = { it },
) {
    private var pictures = 0

    /** How much had been read when the task last changed something. An answer that says it worked needs a look after that. */
    var lastChangeMark: Int? = null
        private set

    /** Steps that reached somebody else. */
    var outwardActs = 0
        private set

    val savesScreens: Boolean get() = saveScreen != null

    fun now(): Long = clock()

    fun noteChange(ledgerMark: Int) {
        lastChangeMark = ledgerMark
    }

    fun event(e: RunEvent) = quietly { sink.event(e) }

    private fun clean(text: String) = RunEvent.clip(Redactor.text(hide(text)))

    fun confirmation(hit: Irreversible, decision: String) = event(RunEvent.Confirmation(now(), hit.action.name, clean(hit.matched), null, null, decision))

    fun previewed(tool: String, would: ConfirmationRequest) =
        event(RunEvent.Confirmation(now(), would.action.name, clean(would.target).ifEmpty { null }, clean(would.content), would.amount?.let(::clean), PREVIEWED, tool))

    fun approval(origin: Origin, tool: String, hit: Irreversible, risk: Risk, decision: String) {
        if (decision == "allowed" && risk.level.outward) outwardActs++
        event(RunEvent.Approval(now(), origin.step, CallerRules.of(origin).source, tool, hit.action.name, clean(hit.matched), risk.level.name, risk.payment, decision))
    }

    /** [extra]: what only the record gets to know. */
    fun result(
        step: Int, tool: String, verb: Verb?, content: JsonObject, extra: JsonObject, changed: Boolean?, shotId: Int?, durationMs: Long,
        source: String, callId: String, waitMs: Long = 0, timing: StepTiming? = null,
    ) {
        val answered = verb == Verb.AskUser && "answer" in content
        val shown = Redactor.result(verb, if (answered) JsonObject(content + ("answer" to NO_ANSWER)) else content)
        val text = RunEvent.clipResult(Redactor.text(JsonObject(shown + extra).toString()))
        event(RunEvent.ToolResult(now(), step, tool, text, changed, shotId, durationMs, waitMs = waitMs, source = source, callId = callId, timing = timing?.takeIf { it.any }))
    }

    fun nextShot(): Int = ++pictures

    /** Null when it is not kept, so that nothing ever points to a picture that does not exist. */
    fun saveFrame(png: ByteArray): Int? {
        val save = saveScreen ?: return null
        val id = nextShot()
        return id.takeIf { quietly { save(id, png) } }
    }

    private inline fun quietly(write: () -> Unit): Boolean = try {
        write()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        // The step was made. A full disk must not undo that.
        false
    }

    private companion object {
        val NO_ANSWER = JsonPrimitive("(user's answer, not recorded)")
    }
}
