package com.shlok.ezer.core.engine.phonedata

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.action.AskWords
import com.shlok.ezer.core.action.Risk as ApprovalRisk
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Entry
import com.shlok.ezer.core.tool.Recipient
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.capField
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.int
import com.shlok.ezer.core.tool.str
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Where the questions about phone data say they come from. */
private const val SOURCE = "ezer:$PHONE_DATA"

internal object PhoneDataGroup {
    val tools: List<AgentTool> = listOf(PhoneDataRead, PhoneDataWrite, SmsSend)
}

internal sealed class PhoneDataTool(
    toolName: String, final override val verb: Verb, final override val risk: Risk, final override val label: String, fields: Map<String, JsonObject>, required: List<String>,
) : AgentTool {
    final override val def = ToolDef(toolName, Prompts.tool(toolName), fields, required)
    final override val capability get() = PHONE_DATA
    final override val offScreen get() = true
    override fun toString() = name
    final override fun available(ctx: ToolContext): Boolean = ctx[PhoneDataCapability.KEY] != null

    /** What the phone answers, or why it could not. */
    protected suspend fun ask(ctx: ToolContext, call: suspend (PhoneDataPort) -> JsonObject): ToolExecution = try {
        ToolExecution(call(ctx[PhoneDataCapability.KEY]!!.port))
    } catch (e: CancellationException) {
        throw e
    } catch (e: SecurityException) {
        fail("permission_missing", e.message ?: "Android did not grant the permission for this data.")
    } catch (e: Exception) {
        fail("phone_data_failed", e.message ?: e.javaClass.simpleName)
    }

    protected fun Args.kind(all: List<String>): String = str("kind")!!.takeIf { it in all } ?: throw ArgError("kind", "one of ${all.joinToString(", ")}")
    protected fun JsonObject.word(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
}

internal object PhoneDataRead : PhoneDataTool(
    "phone_data_read", Verb.PhoneDataRead, Risk.Read, "Read phone data",
    linkedMapOf(
        "kind" to str("What to read.", PhoneDataKinds.read), "query" to str("Text to match (sender, number, name, title, body, file name...)."),
        "id" to str("Item id from an earlier result (message, thread, contact, event, file...)."),
        "from" to str("Start of the time range: ISO date/time (2026-11-01 or 2026-11-01T08:00) or epoch milliseconds."),
        "to" to str("End of the time range, same forms as from. A date without a time includes that whole day."), "limit" to int("Maximum items, 1-500 (default 50).", 1, 500),
        "type" to str("Sub-type: health record type (steps, heart_rate, sleep, distance, calories, weight...), media type (image, video, audio, file), sms box (inbox, sent, draft, all), setting namespace (system, secure, global)."),
        "key" to str("Setting key for system_setting; package name for app_usage or apps."),
        "seconds" to int("system_audio: how long to record (default 15); sms_code: how long to wait for the code (default 60). 1-600.", 1, 600),
    ),
    listOf("kind"),
) {
    override val entry get() = Entry.Opens
    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution = a.kind(PhoneDataKinds.read).let { kind -> ask(ctx) { it.read(kind, a.o) } }
}

internal object PhoneDataWrite : PhoneDataTool(
    "phone_data_write", Verb.PhoneDataWrite, Risk.Write, "Change phone data",
    linkedMapOf(
        "kind" to str("What to change.", PhoneDataKinds.write), "id" to str("Item id to change or delete (message, thread, call, contact, event)."),
        "op" to str("For app: force_stop, disable, enable, uninstall, clear_data, grant, revoke. For toggle/screen: on, off, lock, brightness, or the value to set."),
        "type" to str("system_setting only: setting namespace (default system).", PhoneDataKinds.namespaces),
        "target" to str("Package name (app), toggle name (wifi, bluetooth, mobile_data, airplane, location, nfc, dnd, auto_rotate), setting key, or permission for grant/revoke."),
        "value" to str("New value: setting value, clipboard text, brightness 0-255, sms body..."),
        "fields" to buildJsonObject {
            put("type", "object")
            put("description", "Fields for saving: contact {name, phones[], emails[], org, note}; calendar {title, start, end, all_day, location, description, reminder_minutes}; sms_insert {address, body, box: inbox|sent|draft, date}; health_write {type, value, start, end, unit}.")
            put("additionalProperties", true)
        },
    ),
    listOf("kind"),
) {
    override val logged get() = true
    override val wideTarget get() = true

    override fun approvalRisk(args: JsonObject): ApprovalRisk {
        val app = said(args)
        return when {
            args.word("kind") in PhoneDataKinds.irreversible -> ApprovalRisk(ActionRisk.Irreversible)
            resets(args) -> ApprovalRisk(ActionRisk.Irreversible, ask = ConfirmationRequest(IrrevAction.delete, app, "$label:$app", null, SOURCE))
            else -> ApprovalRisk(ActionRisk.Change)
        }
    }

    override fun askFirst(args: JsonObject): ConfirmationRequest? {
        val action = when (args.word("kind")) { in PhoneDataKinds.irreversible -> IrrevAction.delete; "app", "system_setting" -> IrrevAction.other; else -> return null }
        return ConfirmationRequest(action, "", AskWords.lines(label, args), null, SOURCE)
    }

    /** These take an app away, or everything it holds. */
    private fun resets(args: JsonObject) = args.word("kind") == "app" && args.word("op") in setOf("uninstall", "clear_data")

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val kind = a.kind(PhoneDataKinds.write)
        // Left alone these would be dropped without a word, and the wrong thing written.
        a.o["fields"]?.let { if (it !is JsonObject && it !is JsonNull) throw ArgError("fields", "must be an object") }
        return ask(ctx) { it.write(kind, a.o) }
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String = said(o)

    private fun said(args: JsonObject) = listOf("kind", "op", "target", "id").map { args.word(it) }.filter { it.isNotEmpty() }.joinToString(" ")
}

internal object SmsSend : PhoneDataTool(
    "sms_send", Verb.SmsSend, Risk.Write, "Send text message",
    linkedMapOf(
        "to" to str("Recipient phone number."), "text" to str("Message text; long text is split into parts automatically."),
        "sim" to str("Optional SIM subscription id from phone_data_read kind=device_status; leave out for the default SIM."),
    ),
    listOf("to", "text"),
) {
    override val logged get() = true
    override val wideTarget get() = true
    override fun approvalRisk(args: JsonObject) = ApprovalRisk(ActionRisk.Irreversible)
    override fun askFirst(args: JsonObject) = ConfirmationRequest(IrrevAction.send, capField(args.word("to")), AskWords.whole(args.word("text")), null, SOURCE)
    override fun recipient(args: JsonObject): Recipient? = args["to"]?.let { Recipient(args.word("to"), SOURCE, args.word("text")) }

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val to = a.str("to", max = 40)!!
        // The radio takes a name as well and answers nothing useful.
        if (to.trim().length < 3 || to.none { it.isDigit() } || to.any { it.isLetter() }) throw ArgError("to", "must be a phone number; phone_data_read with kind=contacts has the numbers of the user's contacts")
        val text = a.str("text", max = 5_000)!!
        val sim = a.str("sim", max = 40)
        return ask(ctx) { it.sendSms(to, text, sim) }
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String = o.word("to")
}

/** What the phone data tools can be asked for. */
internal object PhoneDataKinds {
    val read = listOf(
        "sms", "sms_code", "sms_thread", "call_log", "contacts", "contact", "calendar", "health", "media", "clipboard", "device_status", "location", "app_usage", "app_storage", "apps",
        "system_setting", "notifications", "system_audio",
    )
    val write = listOf(
        "sms_insert", "sms_mark_read", "sms_delete", "call_log_delete", "contact_save", "contact_delete", "calendar_save", "calendar_delete", "health_write", "clipboard", "system_setting",
        "toggle", "app", "screen",
    )
    val irreversible = setOf("sms_delete", "call_log_delete", "contact_delete", "calendar_delete")
    val namespaces = listOf("system", "secure", "global")
}
