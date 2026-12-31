package com.shlok.ezer.core.action

import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.Irreversible
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.tool.capField
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * What the owner reads before something is sent or deleted in [ApprovalMode.Ask]. It is taken from the screen or from the call itself,
 * never from what the model says about it. After the answer it is built again, and the step runs only when it is still the same.
 */
internal object AskWords {
    /** A dialog says what it is about in a few lines. A page with more than that is not repeated. */
    private const val DIALOG_LINES = 6
    private const val MOST = 5_000

    fun ofScreen(hit: Irreversible, screen: ScreenSnapshot?, typing: String?): ConfirmationRequest {
        val shown = screen?.elements.orEmpty().filter { !it.secret }
        val title = title(shown)
        val written = listOfNotNull(typing?.takeIf { screen?.elements.orEmpty().none { it.focused && it.secret } }) +
            shown.filter { it.editable && !it.hint && !it.searchField && !(typing != null && it.focused) }.map { it.name.trim() }
        val said = shown.filter { !it.editable && !it.clickable }.map { it.name.trim() }.filter { it.isNotEmpty() && it != title }
        val about = when (hit.action) {
            IrrevAction.send, IrrevAction.submit -> written.filter { it.isNotEmpty() }
            else -> said.takeIf { it.size <= DIALOG_LINES }.orEmpty()
        }
        return ConfirmationRequest(hit.action, capField(title.orEmpty()), whole(about.ifEmpty { listOf(hit.matched) }.joinToString("\n")), null,
            screen?.packageName.orEmpty())
    }

    fun ofTool(label: String, tool: String, args: JsonObject): ConfirmationRequest = ConfirmationRequest(IrrevAction.other, "",
        lines(label, args), null, "ezer:$tool")

    /** The text that is about to be sent, as it stands in the field. */
    fun written(screen: ScreenSnapshot?, typing: String?): String = ofScreen(Irreversible(IrrevAction.send, ""), screen, typing).content

    /** Long texts stay whole: the step runs only when they are the same afterwards, and a cut end could hide something. */
    fun whole(text: String): String = text.trim().let { if (it.length <= MOST) it else it.takeWhole(MOST - 1) + "…" }

    fun lines(label: String, args: JsonObject): String =
        whole(listOf(label).plus(args.entries.map { (k, v) -> "$k: ${(v as? JsonPrimitive)?.contentOrNull ?: v}" }).joinToString("\n"))

    fun ofUnknownSpot(screen: ScreenSnapshot?): ConfirmationRequest =
        ConfirmationRequest(IrrevAction.other, "", UNKNOWN_SPOT, null, screen?.packageName.orEmpty())

    /**
     * One yes may stand for the next one only when the title says who it goes to. A page with more than one field to fill in, such as a mail,
     * has the recipient in one of them and the same title for everybody.
     */
    fun standsForTask(r: ConfirmationRequest, screen: ScreenSnapshot?): Boolean =
        r.target.isNotBlank() && oneField(screen)

    fun oneField(screen: ScreenSnapshot?): Boolean = screen?.elements.orEmpty().count { it.editable && !it.searchField } <= 1

    /** The first line of the title area: the name of the chat, the page or the dialog. */
    fun title(shown: List<UiElement>): String? = shown
        .filter { !it.editable && it.role != "button" && it.bounds.size == 4 && it.bounds[1] <= ConfirmationGate.TITLE_BAND && it.name.any(Char::isLetterOrDigit) }
        .minWithOrNull(compareBy({ it.bounds[1] }, { it.bounds[0] }))?.name?.trim()

    const val UNKNOWN_SPOT = "Tap a spot that has no readable name"
}
