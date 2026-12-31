package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.engine.tool.error
import com.shlok.ezer.core.engine.tool.worked
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.SecretText
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The record of what the entry did. Nothing gets in here with a real code, password or key: every text goes through [secrets] first,
 * whoever hands it in. A record that cannot be written never ends the task.
 */
class StepLog(
    private val sink: RunSink,
    private val secrets: SecretText,
    private val clock: () -> Long,
    /** Null when pictures are not kept. */
    private val savePicture: ((Int, ByteArray) -> Unit)? = null,
) {
    private val lock = Any()
    private var shots = 0
    private var sends = 0

    val savesPictures: Boolean get() = savePicture != null

    /** Steps that sent something, or may have. */
    val outwardSteps: Int get() = synchronized(lock) { sends }

    fun now(): Long = clock()

    fun event(e: RunEvent) = quietly { sink.event(e) }

    fun decided(step: Int, source: String, tool: String, judged: Judged, decision: String) {
        val hit = judged.hit ?: return
        event(RunEvent.Approval(now(), step, source, tool, hit.action.name, clean(hit.matched), judged.risk.level.name, judged.risk.payment, decision))
    }

    /** A card, or a step that needed one. [decision] is null while the question is open. */
    fun card(action: IrrevAction, target: String?, content: String?, amount: String?, decision: String?, tool: String? = null) =
        event(RunEvent.Confirmation(now(), action.name, target?.let(::clean), content?.let(::clean), amount?.let(::clean), decision, tool))

    fun card(request: ConfirmationRequest, decision: String?, tool: String? = null) =
        card(request.action, request.target.ifEmpty { null }, request.content, request.amount, decision, tool)

    /** Something the entry decided without knowing the target for certain. */
    fun note(name: String, detail: String) = event(RunEvent.State(now(), name, clean(detail)))

    fun result(step: Int, source: String, call: Part.ToolCall, verb: Verb?, exec: ToolExecution, shotId: Int? = null, durationMs: Long = 0) = quietly {
        val shown = Redactor.result(verb, exec.content).let { if (verb == Verb.AskUser && "answer" in it) JsonObject(it + ("answer" to NO_ANSWER)) else it }
        val whole = secrets.hide(JsonObject(shown + exec.record)) as JsonObject
        sink.event(RunEvent.ToolResult(now(), step, call.name, RunEvent.clip(Redactor.text(whole.toString())), exec.changed, shotId, durationMs, exec.waitMs,
            source, call.id))
    }

    /** One line of what was done, for the summary. Reads are not listed here. */
    fun made(step: Int, source: String, call: Part.ToolCall, exec: ToolExecution, sent: Boolean, happened: Happened) {
        if (sent && happened != Happened.No && (exec.worked || happened == Happened.Maybe)) synchronized(lock) { sends++ }
        val effect = ((exec.content["effect"] as? JsonObject)?.get("kind") as? JsonPrimitive)?.contentOrNull ?: exec.error
        event(RunEvent.Activity(now(), step, "act", call.name, exec.place?.name?.let(::clean), effect, exec.observations.map { it.id }, source, call.id,
            failed = !exec.worked, outward = sent, mcpConnector = (exec.record["mcpConnector"] as? JsonPrimitive)?.contentOrNull))
    }

    fun nextShot(): Int = synchronized(lock) { ++shots }

    fun picture(id: Int, png: ByteArray) = quietly { savePicture?.invoke(id, png) }

    private fun clean(text: String): String = RunEvent.clip(Redactor.text(secrets.hide(text)))

    private inline fun quietly(write: () -> Unit) {
        try { write() } catch (e: CancellationException) { throw e } catch (e: Exception) { /* The step was made. A full disk must not undo that. */ }
    }

    private companion object { val NO_ANSWER = JsonPrimitive("(user's answer, not recorded)") }
}
