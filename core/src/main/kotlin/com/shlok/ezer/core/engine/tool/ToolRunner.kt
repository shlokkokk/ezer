package com.shlok.ezer.core.engine.tool

import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.prompt.Feedback
import com.shlok.ezer.core.engine.run.ManualControl
import com.shlok.ezer.core.engine.run.SKIPPED_FOR_NEW_MESSAGE
import com.shlok.ezer.core.engine.run.waitOrSteer
import com.shlok.ezer.core.safety.gate.SecretText
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Puts a call through to its tool: reads the arguments, turns every failure into an answer, and keeps real codes from the model. */
class ToolRunner(
    private val book: ToolBook,
    private val former: FormerNames,
    private val secrets: SecretText,
    /** The surface in use, for the group that opens. */
    private val surface: () -> String? = { null },
    private val hold: Hold = Hold.None,
) {
    /** Keeps the user's hands and the steps of the task apart. */
    interface Hold {
        suspend fun around(tool: EngineTool, block: suspend () -> ToolExecution): ToolExecution
        object None : Hold { override suspend fun around(tool: EngineTool, block: suspend () -> ToolExecution) = block() }
    }

    /** A plain read. Everything else has to go through the entry for actions. */
    suspend fun read(call: Part.ToolCall, step: Int): ToolExecution {
        val tool = book.find(call.name)
        if (tool != null && !tool.reads(ToolArgs.parseOrNone(call.argsJson)))
            return failed("not_a_read", Feedback.format("not_a_read", "tool" to call.name), recoverable = false)
        return run(call, step)
    }

    /** Runs whatever the call names. The entry for actions is the only caller for tools that change something. */
    suspend fun run(call: Part.ToolCall, step: Int): ToolExecution {
        val tool = book.find(call.name) ?: return unknown(call)
        val opened = book.openFor(tool, surface())
        val result = try { hold.around(tool) { answer(tool, call, step) } }
        catch (e: ManualControl.Interrupted) { failed(ManualControl.CHANGED, e.message.orEmpty()) }
        val next = result.followUpTools.mapNotNull { verb -> book.tools().firstOrNull { it.verb == verb } }.flatMap { book.openFor(it, null) }
        val all = (opened + next).distinct()
        return if (all.isEmpty()) result else result.with(content = JsonObject(result.content + (MORE_TOOLS to JsonPrimitive(all.joinToString("\n") {
            Feedback.format("group_opened", "group" to it, "examples" to book.examples(it).joinToString())
        }))))
    }

    private suspend fun answer(tool: EngineTool, call: Part.ToolCall, step: Int): ToolExecution {
        val raw = try {
            val given = ToolArgs.parse(call.argsJson)
            val args = ToolArgs(tool.name, tool.sheet, if (tool.verb in WRITES_SECRETS) secrets.fill(given) as JsonObject else given)
            val running = RunningCall(call.id, step, call)
            if (!tool.yields) tool.run(args, running)
            else waitOrSteer { tool.run(args, running) } ?: ToolExecution(JsonObject(mapOf("ok" to JsonPrimitive(false), "error" to JsonPrimitive(SKIPPED_FOR_NEW_MESSAGE))))
        } catch (e: ArgProblem) {
            failed("invalid_arguments", e.message.orEmpty())
        } catch (e: AppAccessDenied) {
            throw e
        } catch (e: ManualControl.Interrupted) {
            throw e
        } catch (e: TimeoutCancellationException) {
            // A time limit inside the tool. Only when the task itself is stopped does it go on upwards.
            currentCoroutineContext().ensureActive()
            broken(tool, e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            broken(tool, e)
        }
        return hidden(tool, call, raw)
    }

    private fun broken(tool: EngineTool, e: Exception) =
        failed("operation_failed", Feedback.format("operation_failed", "tool" to tool.name, "error" to (e.message ?: e::class.simpleName)))

    private fun hidden(tool: EngineTool, call: Part.ToolCall, r: ToolExecution): ToolExecution {
        // This one was asked for as a code, so it is one whatever it looks like.
        if (tool.verb == Verb.PhoneDataRead && "sms_code" in call.argsJson) r.content.textAt("code")?.let(secrets::code)
        return r.with(
            content = secrets.hide(r.content) as JsonObject,
            screenElements = r.screenElements?.let { secrets.hide(it) as JsonArray },
            observations = r.observations.map { it.copy(text = secrets.hide(it.text)) },
        )
    }

    private fun unknown(call: Part.ToolCall): ToolExecution {
        val name = call.name
        val now = former.replacements(name, ToolArgs.parseOrNone(call.argsJson)).filter { book.find(it) != null }
        val instead = former.retiredAs(name)
        val message = when {
            instead != null -> Feedback.format("unknown_tool_retired", "name" to name, "instead" to instead)
            now.isNotEmpty() -> Feedback.format("unknown_tool_renamed", "name" to name, "tools" to now.joinToString(" or "))
            else -> Feedback.format("unknown_tool", "name" to name, "tools" to book.offered().joinToString { it.name })
        }
        return failed("unknown_tool", message, more = mapOf("tool" to JsonPrimitive(name)))
    }

    companion object {
        private const val MORE_TOOLS = "moreTools"

        /** Only these get the real value in place of its stand-in: a field, a message, or the card the user reads. Never an address. */
        internal val WRITES_SECRETS = setOf(Verb.TypeText, Verb.PhoneRun, Verb.SmsSend, Verb.RequestConfirmation)
    }
}
