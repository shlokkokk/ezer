package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.engine.tool.LinkRules
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.screen.uistate.ScreenFamily
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.SubActions
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

const val PHONE: String = "phone"

/** What the numbers of the screens read from the phone begin with. */
const val PHONE_SNAPSHOT_PREFIX: String = "p"

/** What the screen tools need to know to work on the phone. */
val PHONE_FAMILY: ScreenFamily = ScreenFamily(
    id = PHONE, snapshotPrefix = PHONE_SNAPSHOT_PREFIX, routable = true, sandboxCallable = true,
    ownPrompts = setOf("observe", "back", "scroll", "type_text", "clear_text"),
)

/** The tools that only a phone has. */
internal object PhoneGroup {
    val tools: List<AgentTool> = listOf(
        PhoneQuery, PhoneFind, PhoneExtract, PhoneCollect, PhoneWait, PhoneEventTool, PhoneDialog, PhoneGesture, SetWheel, PhoneRun, DoEach, PhoneCommand,
        ListApps, LaunchApp, TakeUserApp, PresentToUser, AppAfterTask, ShareText, ShareAudio, ShareImage, ShareVideo, OpenLink,
        SetAlarm, SetTimer, ShowAlarms, AddCalendarEvent, BulkAddCalendarEvents,
    )
}

internal sealed class PhoneTool(
    toolName: String, final override val verb: Verb, final override val risk: Risk, final override val label: String?,
    fields: Map<String, JsonObject> = emptyMap(), required: List<String> = emptyList(), words: List<Pair<String, Any?>> = emptyList(),
) : AgentTool {
    final override val def = ToolDef(toolName, Prompts.tool(toolName, *words.toTypedArray()), fields, required)
    final override val capability get() = PHONE
    final override val sandboxCallable get() = true
    override fun toString() = name
}

internal val ToolContext.phone: PhoneCapability? get() = this[PhoneCapability.KEY]

internal val ToolExecution.worked: Boolean get() = content["ok"] == JsonPrimitive(true)

/** A refusal whose name says it all. */
internal fun plain(code: String) = ToolExecution(buildJsonObject { put("ok", false); put("error", code) })

internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.flag(key: String): Boolean = this[key] == JsonPrimitive(true)
internal fun JsonObject.list(key: String): List<JsonObject> = (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

/** A field that is there and not null. */
internal fun JsonObject.given(key: String): Boolean = this[key].let { it != null && it !is JsonNull }

internal fun Args.packageName(): String = str("package", max = 300)!!.takeIf(LinkRules.PACKAGE::matches) ?: throw ArgError("package", "must be an Android package name")

/** The same answer with [more] added to its hint. */
internal fun ToolExecution.hinting(more: String): ToolExecution =
    with(content = JsonObject(content + ("hint" to JsonPrimitive(listOfNotNull(content.text("hint"), more).joinToString(" ")))))

/** Runs other tools as parts of this call, each with the checks it has on its own. */
internal class Steps(private val ctx: ToolContext, private val runner: SubActions) {
    private var n = 0
    suspend fun run(tool: String, args: JsonObject = JsonObject(emptyMap())): JsonObject = runner.run(Part.ToolCall("${ctx.callId}.${++n}", tool, args.toString())).content
}

internal fun ToolContext.steps(): Steps? = sub?.let { Steps(this, it) }
