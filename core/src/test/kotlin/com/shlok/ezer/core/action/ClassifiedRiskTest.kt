package com.shlok.ezer.core.action

import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.Irreversible
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test
import com.shlok.ezer.core.testing.verb

class ClassifiedRiskTest {
    private fun el(ref: String, role: String, name: String, b: List<Int>, editable: Boolean = false, secret: Boolean = false, focused: Boolean = false) =
        UiElement(ref, role, name, 0, 0, b, null, !editable, editable, false, focused = focused, secret = secret)
    private val screen = ScreenSnapshot("s1", "com.any", listOf(
        el("@e1", "Switch", "Privacy protection", listOf(0, 0, 999, 100)),
        el("@e2", "TextView", "Privacy policy", listOf(0, 100, 999, 200)),
        el("@e3", "Button", "Change password", listOf(0, 200, 999, 300)),
        el("@e4", "EditText", "", listOf(0, 300, 999, 400), editable = true, secret = true, focused = true),
        el("@e5", "Button", "Uninstall", listOf(0, 400, 999, 500)),
        el("@e6", "Button", "OK", listOf(0, 500, 999, 600)),
    ), 1080, 2400)
    private val shop = screen.copy(elements = screen.elements + el("@e7", "TextView", "Total $25", listOf(0, 600, 999, 700)))

    private fun assess(tool: String, hit: Irreversible? = null, on: ScreenSnapshot? = screen) = ClassifiedRisk.assess(verb(tool), hit) { on }

    @Test fun levelsFollowTheClassifier() {
        assertEquals(Risk(ActionRisk.Read), assess("phone_back"))
        assertEquals(Risk(ActionRisk.Read), assess("phone_scroll"))
        assertEquals(Risk(ActionRisk.Change), assess("phone_tap"))
        assertEquals(Risk(ActionRisk.External), assess("phone_tap", Irreversible(IrrevAction.send, "Send")))
        assertEquals(Risk(ActionRisk.External), assess("phone_tap", Irreversible(IrrevAction.submit, "Submit")))
        assertEquals(Risk(ActionRisk.Irreversible), assess("phone_tap", Irreversible(IrrevAction.delete, "Delete")))
        assertEquals(Risk(ActionRisk.Unknown), assess("phone_tap", Irreversible(IrrevAction.other, "Other")))
    }

    @Test fun onlySpendingMoneyIsPayment() {
        assertEquals(Risk(ActionRisk.Irreversible, payment = true), assess("phone_tap", Irreversible(IrrevAction.pay, "Pay")))
        assertEquals(Risk(ActionRisk.Irreversible, payment = true), assess("phone_tap", Irreversible(IrrevAction.order, "Place order")))
        assertEquals(Risk(ActionRisk.External), assess("phone_tap", Irreversible(IrrevAction.submit, "Submit"), on = shop))
        for (tool in listOf("phone_tap", "phone_type_text")) assertEquals(false, assess(tool).payment)
        assertEquals(false, assess("phone_tap", Irreversible(IrrevAction.delete, "Delete account")).payment)
        assertEquals(false, assess("phone_tap", Irreversible(IrrevAction.send, "Send")).payment)
        val typed = screen.copy(elements = screen.elements + el("@e7", "EditText", "¥25", listOf(0, 600, 999, 700), editable = true))
        assertEquals(false, assess("phone_tap", Irreversible(IrrevAction.submit, "Submit"), on = typed).payment)
        assertEquals(Risk(ActionRisk.Change), assess("phone_tap", on = shop))
    }

    @Test fun arbitraryAmountsDoNotTurnOrdinaryActionsIntoPayments() {
        val salary = screen.copy(elements = screen.elements + listOf(
            el("@e7", "TextView", "$150-200/day", listOf(0, 600, 999, 660)),
            el("@e8", "Button", "Submit", listOf(0, 700, 999, 760)),
        ))
        assertEquals(Risk(ActionRisk.External), assess("phone_tap", Irreversible(IrrevAction.submit, "Submit"), on = salary))
        assertEquals(Risk(ActionRisk.External), assess("phone_tap", Irreversible(IrrevAction.submit, "Chat now"), on = salary))
        assertEquals(Risk(ActionRisk.Irreversible), assess("phone_tap", Irreversible(IrrevAction.delete, "Delete"), on = salary))
        assertEquals(false, assess("phone_tap", Irreversible(IrrevAction.submit, "Submit"), on = shop).payment)
        val unreadableTotal = screen.copy(elements = screen.elements + el("@e9", "TextView", "Total", listOf(0, 600, 999, 660)))
        assertEquals(false, assess("phone_tap", Irreversible(IrrevAction.submit, "Submit"), on = unreadableTotal).payment)
        val paySheet = salary.copy(elements = salary.elements + el("@e9", "TextView", "Payment method", listOf(0, 800, 999, 860)))
        assertEquals(false, assess("phone_tap", Irreversible(IrrevAction.submit, "Submit"), on = paySheet).payment)
        assertEquals(true, assess("phone_tap", Irreversible(IrrevAction.order, "Place order"), on = salary).payment)
        assertEquals(true, assess("phone_tap", Irreversible(IrrevAction.pay, "Confirm transfer"), on = salary).payment)
    }

    @Test fun coordinateTapsUseTheSmallestElementThere() {
        assertEquals("Change password", ClassifiedRisk.target(verb("phone_tap"), buildJsonObject { put("x", 500); put("y", 250) }, screen)?.name)
    }
}
