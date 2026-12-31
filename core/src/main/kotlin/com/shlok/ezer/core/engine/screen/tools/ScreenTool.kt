package com.shlok.ezer.core.engine.screen.tools

import com.shlok.ezer.core.engine.screen.PressKeys
import com.shlok.ezer.core.engine.screen.session.INTERFACES
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.screen.uistate.ScreenFamily
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.int
import com.shlok.ezer.core.tool.str
import kotlinx.serialization.json.JsonObject

/** A tool every kind of screen has: `phone_tap` and `web_tap` are the same one for two of them. */
internal abstract class ScreenTool(
    val family: ScreenFamily, val base: String, final override val verb: Verb, final override val risk: Risk, final override val label: String?,
    fields: Map<String, JsonObject> = emptyMap(), required: List<String> = emptyList(), vararg words: Pair<String, Any?>,
) : AgentTool {
    final override val name: String = family.tool(base)
    final override val capability: String get() = family.id
    final override val promptFile: String = if (base in family.ownPrompts) name else base

    /** The names of the tools the text points to, as this kind of screen calls them. */
    final override val def: ToolDef = ToolDef(name, Prompts.tool(promptFile, *MIRRORED.map { it to family.tool(it) }.toTypedArray(), *words), fields, required)

    /** A picture is only for a model that sees it, never for a script. */
    final override val sandboxCallable: Boolean get() = family.sandboxCallable && verb !in PICTURES
    final override fun available(ctx: ToolContext): Boolean = ctx[INTERFACES]?.sessions?.containsKey(family.id) == true && usable(ctx)
    protected open fun usable(ctx: ToolContext): Boolean = true
    override fun toString() = name

    companion object {
        private val PICTURES = setOf(Verb.Screenshot, Verb.Describe, Verb.FindVisually)
        val MIRRORED: List<String> = listOf("observe", "list_elements", "screenshot", "describe", "find_visually", "tap", "scroll", "swipe", "type_text", "clear_text", "back", "press_key", "diagnose")

        /** The keys that can be pressed there, by name. */
        fun keyNames(family: ScreenFamily): List<String> = PressKeys.BY_NAME.filterValues { family.keys == null || it in family.keys }.keys.toList()

        fun of(family: ScreenFamily): List<ScreenTool> = listOf(
            Observe(family), ListElements(family), Screenshot(family), Describe(family), FindVisually(family), Tap(family), Scroll(family), Swipe(family), TypeText(family), ClearText(family), Back(family),
            PressKey(family), Diagnose(family),
        )
    }
}

/** A tool that does something on the screen: the model gets to see what came of it. */
internal abstract class ActingTool(
    family: ScreenFamily, base: String, verb: Verb, risk: Risk, label: String, fields: Map<String, JsonObject> = emptyMap(), required: List<String> = emptyList(), vararg words: Pair<String, Any?>,
) : ScreenTool(family, base, verb, risk, label, fields, required, *words) {
    final override val batchable: Boolean get() = true
    final override val routable: Boolean get() = family.routable
    final override val showsScreenAfter: Boolean get() = true
    final override val reportsEffect: Boolean get() = true
    final override val logged: Boolean get() = true
}

private const val GRID = "Normalized 0-999 (0,0 is top-left, 999,999 is bottom-right) over the latest screen."

internal fun point(before: String = "") = int(before + GRID, 0, 999)

internal val REF_FIELDS: Map<String, JsonObject> = linkedMapOf(
    "ref" to str("Element ref such as @e3 from the latest read of this screen; must be paired with its snapshotId."),
    "snapshotId" to str("snapshotId of the screen read that produced the ref. A mismatch returns ref_expired."),
)
