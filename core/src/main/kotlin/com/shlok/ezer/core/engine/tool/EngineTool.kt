package com.shlok.ezer.core.engine.tool

import com.shlok.ezer.core.action.Risk as StepRisk
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.GateTarget
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.ToolInfo
import kotlinx.serialization.json.JsonObject

/** What is still there after a tool ran. A preview is made from this, so a tool that says nothing counts as one that changes things. */
enum class Leaves {
    /** It reads, waits or answers. */
    Nothing,

    /** Gone when the task ends: a question, a loaded guide, a file in the workspace. */
    Task,

    /** It works a screen. What stays depends on the button, so the button is judged each time. */
    Screen,

    /** Saved, changed or deleted on this phone. */
    Phone,

    /** Sent, bought or changed somewhere else. */
    Outside,
    Undeclared;

    val stays: Boolean get() = this == Phone || this == Outside || this == Undeclared
}

/** How a tool of a folded group behaves while the group is closed. */
enum class Door {
    /** Listed only when the group is open. */
    Inside,

    /** Always listed. Calling it opens the group. */
    Opens,

    /** Always listed. Calling it opens nothing. */
    Alone,
}

/** Name of one place something goes to, as the step itself gives it: a number, an address, a chat. */
data class Destination(val to: String, val app: String, val text: String)

/** What the model is told about a tool. [brief] stands in for [description] while the group is closed. */
data class ToolSheet(
    val description: String,
    val fields: Map<String, JsonObject> = emptyMap(),
    val required: List<String> = emptyList(),
    val brief: String? = null,
) {
    /** The tool has a `reason` of its own, so the step label must not be added or taken out. */
    val ownReason: Boolean get() = REASON in fields

    companion object { const val REASON = "reason" }
}

/** One call while it runs. [step] is 0 in a replay. */
class RunningCall(val id: String, val step: Int, val raw: Part.ToolCall)

/** The contract of one tool. Whatever is not stated takes the careful value. */
interface EngineTool : ToolInfo {
    val sheet: ToolSheet
    val risk: Risk
    val leaves: Leaves get() = Leaves.Undeclared

    override val capability: String? get() = null
    override val batchable: Boolean get() = false
    override val routable: Boolean get() = false
    override val label: String? get() = null
    override val sandboxCallable: Boolean get() = false

    /** How its target on the screen is judged. */
    val touch: GateTarget? get() = null

    /** Works without a screen, so a blocked app in front is no matter. */
    val offScreen: Boolean get() = false
    val writesScreen: Boolean get() = !offScreen && risk != Risk.Read

    /** Runs other tools, each of which goes through the entry again. */
    val composite: Boolean get() = false
    val boundsItself: Boolean get() = composite

    /** Belongs to every screen and is listed with them. */
    val withScreens: Boolean get() = false
    val door: Door get() = Door.Inside

    /** Ends early when the user writes something new. */
    val yields: Boolean get() = false

    /** Does not exist for this task. */
    val available: Boolean get() = true

    /** Exists, but the model is not told about it. */
    val offered: Boolean get() = true

    /** False for a call that writes, of a tool that otherwise reads. */
    fun reads(args: JsonObject): Boolean = risk == Risk.Read
    fun leaves(args: JsonObject): Leaves = leaves
    fun judged(args: JsonObject): StepRisk? = null

    /** The words for the owner, when a mode asks about this call. */
    fun card(args: JsonObject): ConfirmationRequest? = null
    /** Its use counts as a step in the evidence log, and [logTarget] is what the step was about. */
    val logged: Boolean get() = false
    fun logTarget(args: JsonObject): String? = null
    fun destination(args: JsonObject): Destination? = null

    suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution
}
