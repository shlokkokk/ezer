package com.shlok.ezer.core.engine.root

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.action.Risk as ApprovalRisk
import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.engine.safety.gate.CommandSteer
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.engine.safety.gate.RootCommandClass
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.screen.observation.Trust
import com.shlok.ezer.core.engine.screen.Untrusted
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.OutputClip
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.int
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

const val ROOT: String = "root"

/** Where the questions about root commands say they come from. */
const val ROOT_CONFIRM_APP: String = ROOT

sealed interface RootRun {
    data class Done(val exitCode: Int, val timedOut: Boolean, val stdout: String, val stderr: String, val droppedBytes: Long, val durationMs: Long) : RootRun
    data object Denied : RootRun
    data object NoAnswer : RootRun
    data object Unavailable : RootRun
}

interface RootPort {
    suspend fun run(command: String, timeoutMs: Long): RootRun
}

/** Commands as root, on a phone where the user switched them on. */
internal class RootCapability(val port: RootPort) : Capability {
    override val id get() = ROOT
    override fun status() = CapabilityStatus.Available
    override fun tools(): List<AgentTool> = RootGroup.tools
    override fun sections(env: PromptEnv): List<String> = if (RootCommand.name in env.offered) listOf(Prompts.capability(ROOT)) else emptyList()
    override fun onTaskStart(ctx: ToolContext) { ctx[KEY] = this }

    companion object { val KEY = CapabilityKey<RootCapability>("engine_root") }
}

internal object RootGroup { val tools: List<AgentTool> = listOf(RootCommand) }

internal object RootCommand : AgentTool {
    private const val LONGEST = 4_000
    private const val MAX_SECONDS = 300
    private const val DEFAULT_SECONDS = 30

    override val def = ToolDef(
        "root_run_command", Prompts.tool("root_run_command"),
        linkedMapOf(
            "command" to buildJsonObject {
                put("type", "string"); put("description", "The Android shell command to run as root, 1-$LONGEST characters."); put("minLength", 1); put("maxLength", LONGEST)
            },
            "timeoutSec" to int("Time limit in seconds, 1-$MAX_SECONDS (default $DEFAULT_SECONDS). The command is stopped when it runs out.", 1, MAX_SECONDS),
        ),
        listOf("command"),
    )
    override val verb get() = Verb.RootCommand
    override val risk get() = Risk.Write
    override val label get() = "Root command"
    override val capability get() = ROOT
    override val offScreen get() = true
    override val logged get() = true
    override val wideTarget get() = true
    override fun toString() = name
    override fun available(ctx: ToolContext): Boolean = ctx[RootCapability.KEY] != null

    /** A touch, a call or a text as root would reach what the phone tools ask about. It never runs, so nobody is asked either. */
    private fun belongsElsewhere(command: String): CommandSteer.Purpose? = CommandSteer.purpose(command)?.takeIf { CommandSteer.always(it) || CommandSteer.touchesScreen(command) }

    override fun approvalRisk(args: JsonObject): ApprovalRisk {
        val command = args.command().trim()
        return when {
            belongsElsewhere(command) != null -> ApprovalRisk(ActionRisk.Read)
            CommandSteer.resetsApp(command) -> ApprovalRisk(ActionRisk.Irreversible, ask = ConfirmationRequest(IrrevAction.delete, command, "$label: $command", null, ROOT_CONFIRM_APP))
            command.isNotEmpty() && RootCommandClass.classify(command) == RootCommandClass.Kind.ReadOnly -> ApprovalRisk(ActionRisk.Read)
            else -> ApprovalRisk(ActionRisk.Irreversible)
        }
    }

    override fun askFirst(args: JsonObject): ConfirmationRequest? =
        if (approvalRisk(args).level == ActionRisk.Read) null else ConfirmationRequest(IrrevAction.other, "", args.command(), null, ROOT_CONFIRM_APP)

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val command = a.str("command", max = LONGEST)!!
        belongsElsewhere(command)?.let { return fail("use_phone_tool", Feedback.format("system_command.refused", "use" to Feedback[it.feedbackKey]), recoverable = false) }
        val seconds = a.int("timeoutSec", 1, MAX_SECONDS) ?: DEFAULT_SECONDS
        return when (val run = ctx[RootCapability.KEY]!!.port.run(command, seconds * 1_000L)) {
            RootRun.Denied -> fail("root_denied", Feedback["root.denied"], recoverable = false)
            RootRun.NoAnswer -> fail("root_no_answer", Feedback["root.no_answer"], recoverable = false)
            RootRun.Unavailable -> fail("root_unavailable", Feedback["root.unavailable"], recoverable = false)
            is RootRun.Done -> told(command, seconds, run)
        }
    }

    private fun told(command: String, seconds: Int, run: RootRun.Done): ToolExecution {
        val (out, outCut) = OutputClip.clip(run.stdout)
        val (err, errCut) = OutputClip.clip(run.stderr, 1_000, 3_000)
        val hints = listOfNotNull("root.timed_out".takeIf { run.timedOut }, "root.truncated".takeIf { outCut || errCut || run.droppedBytes > 0 })
        val answer = buildJsonObject {
            put("ok", run.exitCode == 0 && !run.timedOut); put("exitCode", run.exitCode); put("timedOut", run.timedOut); put("durationMs", run.durationMs)
            put("stdout", Untrusted.wrap(out)); put("stderr", Untrusted.wrap(err))
            if (run.droppedBytes > 0) put("droppedBytes", run.droppedBytes)
            if (hints.isNotEmpty()) put("hint", hints.joinToString(" ") { Feedback[it] })
        }
        val end = if (run.timedOut) "Stopped after $seconds seconds" else "Exit code ${run.exitCode}"
        // What the output repeats of the command is the model's own word and proves nothing.
        val seen = Observation(ObsKind.Output, "$end:\n$out", source = ROOT, place = Place.command("$name \"${command.takeWhole(200)}\""), trust = Trust.Untrusted, authored = command)
        return ToolExecution(answer, observations = listOf(seen))
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String = o.command()

    private fun JsonObject.command(): String = (this["command"] as? JsonPrimitive)?.contentOrNull.orEmpty()
}
