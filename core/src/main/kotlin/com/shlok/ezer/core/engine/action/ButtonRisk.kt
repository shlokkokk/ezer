package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.action.Risk
import com.shlok.ezer.core.engine.safety.gate.IrreversibleDetector
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.Irreversible
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.flow.filter
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** How much a step that touches the screen can do, from what the button says. */
internal object ButtonRisk {
    private val CHANGING = setOf(Verb.Tap, Verb.TypeText, Verb.ClearText, Verb.PressKey, Verb.Upload, Verb.Interact)

    fun changes(verb: Verb?): Boolean = verb in CHANGING

    /** [screen] is only read for a button whose words say nothing: a sum beside it makes it a payment. */
    fun of(verb: Verb?, hit: Irreversible?, screen: ScreenSnapshot?): Risk = when (hit?.action) {
        null -> Risk(if (changes(verb)) ActionRisk.Change else ActionRisk.Read)
        IrrevAction.send, IrrevAction.submit -> Risk(ActionRisk.External)
        IrrevAction.delete -> Risk(ActionRisk.Irreversible)
        IrrevAction.pay, IrrevAction.order -> Risk(ActionRisk.Irreversible, payment = true)
        IrrevAction.other -> Risk(ActionRisk.Unknown, payment = screen != null && IrreversibleDetector.hasPayableAmount(screen))
    }

    /** The element a step means: the one with its ref, the field being typed into, or the smallest one under the finger. */
    fun target(verb: Verb?, args: JsonObject, screen: ScreenSnapshot): UiElement? {
        fun text(key: String) = (args[key] as? JsonPrimitive)?.contentOrNull
        val ref = text("ref")
        if (ref != null) return screen.elements.find { it.ref == ref }
        if (verb == Verb.TypeText || verb == Verb.ClearText) return screen.elements.find { it.editable && it.focused }
        val x = text("x")?.toDoubleOrNull() ?: return null
        val y = text("y")?.toDoubleOrNull() ?: return null
        return screen.elements.filter { e -> e.bounds.size == 4 && x in e.bounds[0].toDouble()..e.bounds[2].toDouble() && y in e.bounds[1].toDouble()..e.bounds[3].toDouble() }
            .minByOrNull { it.bounds.let { b -> (b[2] - b[0]).toLong() * (b[3] - b[1]) } }
    }
}
