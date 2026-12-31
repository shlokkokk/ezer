package com.shlok.ezer.core.general

import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.PersonText
import com.shlok.ezer.core.engine.screen.session.confirmTarget
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Outcome
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.objArray
import com.shlok.ezer.core.tool.okObj
import com.shlok.ezer.core.tool.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** One question for messages to several people, offered only while the owner wants to be asked before anything is sent. */
internal object AskForList : AgentTool {
    override val verb = Verb.AskForList
    override val label = "Ask for your approval"
    override val risk = Risk.Read
    override val def = ToolDef("ask_for_list", Prompts.tool("ask_for_list"), mapOf(
        "app" to str("Package name of the app that sends them, or \"sms\" for text messages sent with a tool."),
        "messages" to objArray("One entry per message: {to, text}. to is the chat title exactly as the app shows it, or the phone number for sms; text is the exact whole text.", MOST),
    ), listOf("app", "messages"))

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val given = a.str("app")!!.trim()
        val app = if (given == SMS) SMS_APP else ctx.confirmTarget(given)
        val rows = a.arr("messages").orEmpty()
        val people = rows.mapIndexed { i, row ->
            fun field(k: String) = ((row as? JsonObject)?.get(k) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                ?: throw ArgError("messages", "entry ${i + 1} needs a $k")
            PersonText(field("to"), field("text"))
        }.distinct()
        if (people.size !in 2..MOST) throw ArgError("messages", "needs 2 to $MOST different entries; for one message do the step directly")
        val text = people.joinToString("\n") { "${it.to}: ${it.text}" }
        if (text.length > MOST_TEXT) throw ArgError("messages", "is too long for one question (${text.length} of $MOST_TEXT characters); ask in smaller lists")
        return ToolExecution(okObj { put("asked", true) },
            outcome = Outcome.Confirm(ConfirmationRequest(IrrevAction.send, "", text, null, app, people), app, payment = false, byMode = true))
    }

    private const val SMS = "sms"
    /** The name under which the text message tool asks for itself. */
    internal const val SMS_APP = "ezer:phonedata"
    private const val MOST = 30
    private const val MOST_TEXT = 5_000
}
