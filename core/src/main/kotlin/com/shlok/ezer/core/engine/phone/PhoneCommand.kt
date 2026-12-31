package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.action.Risk as ApprovalRisk
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.engine.safety.gate.CommandSteer
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.engine.safety.gate.RootCommandClass
import com.shlok.ezer.core.engine.screen.Untrusted
import com.shlok.ezer.core.engine.screen.session.screen
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Entry
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The shell of the phone. For what another tool can do as well it says so, and after the first time it no longer does it. */
internal object PhoneCommand : PhoneTool(
    "phone_system_command", Verb.PhoneCommand, Risk.Write, "System command",
    mapOf("command" to str("Android shell command. EZER_DISPLAY_ID is the current task's virtual display ID.")), required = listOf("command"),
) {
    override val offScreen get() = true
    override val entry get() = Entry.Opens

    /** Taking an app away, or all it holds, is asked about in the same way as with the tool made for it. */
    override fun approvalRisk(args: JsonObject): ApprovalRisk? {
        val command = args.text("command")?.trim().orEmpty()
        return if (!CommandSteer.resetsApp(command)) null
        else ApprovalRisk(ActionRisk.Irreversible, ask = ConfirmationRequest(IrrevAction.delete, command, "$label: $command", null, "ezer:phone_command"))
    }

    override fun askFirst(args: JsonObject): ConfirmationRequest? {
        val command = args.text("command")?.trim().orEmpty()
        return if (command.isEmpty() || CommandSteer.always(CommandSteer.purpose(command)) || RootCommandClass.classify(command) != RootCommandClass.Kind.Changes) null else ConfirmationRequest(IrrevAction.other, "", command, null, "ezer:phone_command")
    }

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val command = a.str("command", max = 4_000)!!
        val phone = ctx.phone
        val purpose = CommandSteer.purpose(command)
        val instead = purpose?.let { Feedback[it.feedbackKey] }
        if (CommandSteer.refuses(purpose, phone?.commandSteered == true) || CommandSteer.touchesUnseen(command, ctx.screen.peek())) {
            return ToolExecution(buildJsonObject { put("ok", false); put("error", "use_phone_tool"); put("hint", Feedback.format("system_command.refused", "use" to instead!!)) })
        }
        val done = ctx.screen.systemCommand(command) ?: return plain("no_app_open")
        if (instead != null) phone?.commandSteered = true
        val failures = if (done.exitCode == 0) 0 else (phone?.commandFailures ?: 0) + 1
        phone?.commandFailures = failures
        val hints = listOfNotNull(instead, if (failures >= 2) Feedback["system_command.failed_again"] else null)
        return ToolExecution(buildJsonObject {
            put("ok", done.exitCode == 0); put("exitCode", done.exitCode); put("output", Untrusted.wrapWithin(done.output, 65_536))
            if (hints.isNotEmpty()) put("hint", hints.joinToString(" "))
        })
    }
}
