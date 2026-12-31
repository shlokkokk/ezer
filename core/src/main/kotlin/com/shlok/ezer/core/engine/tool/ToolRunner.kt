package com.shlok.ezer.core.engine.tool

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.engine.model.ModelJson.field
import com.shlok.ezer.core.engine.run.ManualControl
import com.shlok.ezer.core.engine.run.SKIPPED_FOR_NEW_MESSAGE
import com.shlok.ezer.core.engine.run.waitOrSteer
import com.shlok.ezer.core.engine.web.ElementFusion.Frame
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.screen.observation.CORE_SOURCE
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.ArgError
import com.shlok.ezer.core.tool.Args
import com.shlok.ezer.core.tool.SubActions
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.failCode
import com.shlok.ezer.core.tool.invalid
import com.shlok.ezer.core.tool.placeAfter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.filter
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put

/**
 * Puts a call through to its tool: reads the arguments, goes to the right screen, turns every failure into an answer, keeps real codes from the
 * model, and notes what the task has seen and done.
 */
internal class ToolRunner(
    private val book: ToolBook, private val former: FormerNames, private val surfaces: SurfaceLayer, private val task: ToolContext, private val hands: Hands,
    /** Hears of everything new the task has seen. */
    private val seen: (Observation) -> Unit,
) {
    private val secrets get() = task.config.secrets
    private val log get() = task.evidence
    private var calls = 0

    /** How many calls are running, one inside the other. */
    private var depth = 0

    suspend fun run(call: Part.ToolCall, step: Int?, sub: SubActions?): ToolExecution = try {
        hands.off(call.name, successful = { it: ToolExecution -> it.content["ok"] != JsonPrimitive(false) }) { opening(call, step, sub) }
    } catch (e: ManualControl.Interrupted) {
        failed(ManualControl.CHANGED, e.message.orEmpty())
    }

    /** Tells the model which more tools there are from now on, because of this call. */
    private suspend fun opening(call: Part.ToolCall, step: Int?, sub: SubActions?): ToolExecution {
        surfaces.skip()
        val tool = book.find(call.name) ?: return unknown(call)
        val first = book.openFor(tool, surfaces.current)
        val result = hidden(tool, call, answered(tool, call, step, sub))
        val next = result.followUpTools.mapNotNull { verb -> task.tools.nameOf(verb)?.let(book::find) }.distinct().mapNotNull(book::openNext)
        val open = listOfNotNull(first) + next
        if (open.isEmpty()) return result
        val more = open.joinToString("\n") { Feedback.format("group_opened", "group" to it, "examples" to book.examples(it).joinToString()) }
        return result.with(content = JsonObject(result.content + (MORE_TOOLS to JsonPrimitive(more))))
    }

    private fun hidden(tool: AgentTool, call: Part.ToolCall, r: ToolExecution): ToolExecution {
        // This one was asked for as a code, so it is one whatever it looks like.
        if (tool.verb == Verb.PhoneDataRead && "sms_code" in call.argsJson) r.content.textAt("code")?.let(secrets::code)
        return r.with(content = secrets.hide(r.content) as JsonObject, screenElements = r.screenElements?.let { secrets.hide(it) as JsonArray })
    }

    /** The real codes and passwords, for a step that writes them somewhere. */
    fun filled(verb: Verb?, args: JsonObject): JsonObject = if (verb in WRITES_SECRETS) secrets.fill(args) as JsonObject else args

    private suspend fun answered(tool: AgentTool, call: Part.ToolCall, step: Int?, sub: SubActions?): ToolExecution {
        val args = try {
            Args(tool.def(task), filled(tool.verb, ToolArgs.parse(call.argsJson)))
        } catch (e: ArgProblem) {
            return invalid(ArgError(e.field, e.what))
        } catch (e: ArgError) {
            return invalid(e)
        }
        task.shots.idAsSnapshot(args.o)?.let { return it }
        surfaces.misaimed(tool, args.o, task.tools)?.let { return it }
        surfaces.enter(tool.aimAt(args.o))
        var worked = false
        try {
            return noted(tool, args, call.id, step ?: ++calls, sub).also { worked = it.worked }
        } finally {
            surfaces.leave(worked)
        }
    }

    /** What belongs to the call that runs. A tool that runs others gets its own back after each of them. */
    private inner class Frame {
        private val id = task.callId
        private val step = task.currentStep
        private val sub = task.sub
        private val connector = task.mcpConnector
        private val waitedMs = task.pacedWaitMs
        private val scrolls = task.idleScrolls

        fun enter(callId: String, number: Int, inner: SubActions?) {
            depth++
            task.callId = callId
            at(number)
            task.sub = inner
            task.mcpConnector = null
            task.pacedWaitMs = 0
            task.idleScrolls = 0
        }

        private fun at(number: Int) {
            task.currentStep = number
            log.step = number
        }

        fun leave() {
            if (--depth > 0) {
                task.callId = id
                at(step)
                task.sub = sub
            }
            task.mcpConnector = connector
            task.pacedWaitMs += waitedMs
            task.idleScrolls += scrolls
        }
    }

    private suspend fun noted(tool: AgentTool, args: Args, callId: String, number: Int, sub: SubActions?): ToolExecution {
        val outer = Frame()
        outer.enter(callId, number, sub)
        try {
            val result = surfaces.around(tool, args.o, task.config.inlineScreen) { reportsEffect ->
                task.reportsEffect = reportsEffect
                try { made(tool, args) } finally { task.reportsEffect = false }
            }
            if (tool.logged) log.logAction(label(), tool.name, tool.logTarget(args.o, result, task), tool.logTyped(args.o, result)?.let(secrets::hide), result, tool.wideTarget)
            val read = remember(result.observations + tool.observations(args.o, result, log), tool.capability)
            if (tool.verb == Verb.TypeText && result.worked && result.content["secret"] == JsonPrimitive(false)) args.o.textAt("text")?.let(log::noteTyped)
            val forRecord = buildMap {
                if (task.idleScrolls > 0) put("idleScrolls", JsonPrimitive(task.idleScrolls))
                task.mcpConnector?.let { put("mcpConnector", JsonPrimitive(it)) }
            }
            return result.with(
                observations = read, place = placeAfter(tool.verb, result.content), waitMs = task.pacedWaitMs,
                record = if (forRecord.isEmpty()) result.record else JsonObject(result.record + forRecord),
            )
        } finally {
            outer.leave()
        }
    }

    private suspend fun made(tool: AgentTool, args: Args): ToolExecution = try {
        if (tool.yieldsToSteer) waitOrSteer { tool.execute(args, task) } ?: failCode(SKIPPED_FOR_NEW_MESSAGE) else tool.execute(args, task)
    } catch (e: AppAccessDenied) {
        throw e
    } catch (e: ArgError) {
        invalid(e)
    } catch (e: TimeoutCancellationException) {
        // A time limit inside the tool. Only when the task itself is stopped does it go on upwards.
        currentCoroutineContext().ensureActive()
        broken(tool, e)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        broken(tool, e)
    }

    private fun broken(tool: AgentTool, e: Exception) =
        failed("operation_failed", Feedback.format("operation_failed", "tool" to tool.name, "error" to (e.message ?: e::class.simpleName)))

    /** Gives those that were new to the task, each with the number an answer can point to. */
    fun remember(found: List<Observation>, from: String?): List<Observation> = found.mapNotNull { o ->
        log.observe(o.copy(source = o.source ?: from ?: CORE_SOURCE, text = secrets.hide(o.text)))?.also(seen)
    }

    /** How a step is named in the notes for the summary. */
    fun label(): String = if (task.currentStep > 0) "step ${task.currentStep}" else "replay"

    private fun unknown(call: Part.ToolCall): ToolExecution {
        val name = call.name
        val now = former.replacements(name, ToolArgs.parseOrNone(call.argsJson)).filter { book.find(it) != null }
        val instead = former.retiredAs(name)
        val message = when {
            instead != null -> Feedback.format("unknown_tool_retired", "name" to name, "instead" to instead)
            now.isNotEmpty() -> Feedback.format("unknown_tool_renamed", "name" to name, "tools" to now.joinToString(" or "))
            else -> Feedback.format("unknown_tool", "name" to name, "tools" to book.names().joinToString())
        }
        return ToolExecution(buildJsonObject { put("ok", false); put("error", "unknown_tool"); put("tool", name); put("message", message); put("recoverable", true) })
    }

    private companion object {
        const val MORE_TOOLS = "moreTools"

        /** Only these put the real code or password in the place of its stand-in: into a field, a message or the card the user reads. Never into an address. */
        val WRITES_SECRETS = setOf(Verb.TypeText, Verb.PhoneRun, Verb.SmsSend, Verb.RequestConfirmation)
    }
}

/** Keeps the user's hands and the steps of the task apart. [control] is null while nobody can take the screen over. */
internal class Hands(private val book: ToolBook) {
    var control: ManualControl? = null
    private val observer = ManualControl.Observer()

    /** [successful]: whether the step has looked at the screen, so that what the user did before that is known now. */
    suspend fun <T> off(name: String, successful: (T) -> Boolean, block: suspend () -> T): T {
        val tool = book.declared(name)
        val now = control
        // The steps inside another tool come here one by one.
        if (now == null || tool != null && (tool.offScreen || tool.composite)) return block()
        val looks = tool?.verb in LOOKS
        return now.automatic(looks, refresh = looks && tool?.verb != Verb.ReadPage, refreshed = successful, observer = observer, block = block)
    }

    suspend fun <T> plain(block: suspend () -> T): T = control?.automatic(observer = observer) { block() } ?: block()

    private companion object {
        val LOOKS = setOf(Verb.Observe, Verb.ListElements, Verb.Screenshot, Verb.ReadPage)
    }
}
