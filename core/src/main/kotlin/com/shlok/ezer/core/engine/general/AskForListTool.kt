package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.engine.tool.ArgProblem
import com.shlok.ezer.core.engine.tool.Leaves
import com.shlok.ezer.core.engine.tool.RunningCall
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.PersonText
import com.shlok.ezer.core.tool.Outcome
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * One question for messages to several people, for a user who wants to be asked before anything is sent.
 * [appOf] gives the name by which the screen of an app is known when the message is really sent.
 */
internal class AskForListTool(private val appOf: (String) -> String) : GeneralTool("ask_for_list", Verb.AskForList, Risk.Read, Leaves.Task, "Ask for your approval") {
    override val sheet = sheet(
        "app" to textField("Package name of the app that sends them, or \"$SMS\" for text messages sent with a tool."),
        "messages" to buildJsonObject {
            put("type", "array")
            put("description", "One entry per message: {to, text}. to is the chat title exactly as the app shows it, or the phone number for sms; text is the exact whole text.")
            put("maxItems", MOST)
            putJsonObject("items") { put("type", "object") }
        }, required = listOf("app", "messages"),
    )

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val given = args.text("app")!!.trim()
        val rows = args.given("messages") as? JsonArray ?: throw ArgProblem("messages", "must be an array")
        val people = rows.mapIndexed { i, row ->
            fun field(name: String) = ((row as? JsonObject)?.get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
                ?: throw ArgProblem("messages", "entry ${i + 1} needs a $name")
            PersonText(field("to"), field("text"))
        }.distinct()
        if (people.size !in 2..MOST) throw ArgProblem("messages", "needs 2 to $MOST different entries; for one message do the step directly")
        val text = people.joinToString("\n") { "${it.to}: ${it.text}" }
        if (text.length > LONGEST) throw ArgProblem("messages", "is too long for one question (${text.length} of $LONGEST characters); ask in smaller lists")
        val app = if (given == SMS) SMS_APP else appOf(given)
        return ToolExecution(answer { put("asked", true) }.content, outcome = Outcome.Confirm(ConfirmationRequest(IrrevAction.send, "", text, null, app, people), app, payment = false, byMode = true))
    }

    internal companion object {
        const val SMS = "sms"

        /** The name under which the text message tool asks for itself. */
        const val SMS_APP = "ezer:phonedata"
        private const val MOST = 30
        private const val LONGEST = 5_000
    }
}
