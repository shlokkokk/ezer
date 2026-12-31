package com.shlok.ezer.core.engine.safety.oldtests

import com.shlok.ezer.core.safety.gate.*
import com.shlok.ezer.core.engine.safety.gate.IrreversibleDetector

import com.shlok.ezer.core.safety.gate.GateTarget
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class FinancialJobTitleTest {
    private val detector = IrreversibleDetector
    private fun element(name: String, ref: String = "@e1", clickable: Boolean = true) =
        UiElement(ref, "button", name, 0, 0, listOf(100, 200, 900, 300), null, clickable, false, false)
    private fun screen(vararg elements: UiElement, id: String = "s1") =
        ScreenSnapshot(id, "com.example.jobs", elements.toList(), 1080, 2400)
    private fun args(value: String) = Json.parseToJsonElement(value).jsonObject

    @Test fun financialJobTitlesAreNotPaymentActions() {
        for (title in listOf(
            "Cross-border payments product manager", "Payments product manager", "Payments engineer", "Payments operations", "Payments architect",
            "Payments specialist", "Transfer accountant", "Settlement accountant", "Payments software engineer", "Payments operations manager",
            "Payments product manager Boston", "Payments product manager (cross-border)", "Payments product manager 20-40K · 15 months",
        )) {
            assertNull(title, detector.matchName(title))
        }
    }

    @Test fun jobTitleClicksWorkForReferencesCoordinatesAndFallbackLabels() {
        val title = "Cross-border payments product manager"
        val s = screen(element(title))
        for (call in listOf(
            """{"ref":"@e1","snapshotId":"s1"}""",
            """{"x":500,"y":250}""",
            """{"x":500,"y":250,"target":"$title","text":"$title","seen":"$title"}""",
        )) assertNull(call, detector.classify(GateTarget.Tap, args(call), s, s))
        for (key in listOf("target", "text", "seen")) {
            assertNull(key, detector.classify(GateTarget.Tap, args("""{"x":500,"y":250,"$key":"$title"}"""), null))
        }
        val card = screen(element(""), element(title, "@e2", clickable = false))
        assertNull(detector.classify(GateTarget.Tap, args("""{"ref":"@e1","snapshotId":"s1"}"""), card))
    }

    @Test fun jobTitleDoesNotSupplyPaymentContext() {
        val title = element("Cross-border payments product manager", clickable = false)
        val salary = element("$150-200/day", "@e2", clickable = false).copy(bounds = listOf(100, 400, 900, 450))
        val s = screen(title, salary)
        assertNull(detector.paymentPage(s))
        assertFalse(detector.hasPayableAmount(s))
        assertNull(detector.matchName("OK", screen(title)))
    }

    @Test fun explicitActionsAndOtherOccurrencesStillMatch() {
        for (label in listOf(
            "Pay", "Confirm payment", "Pay now", "Transfer money to the accountant", "Pay the manager", "Pay with PayPal", "Pay, engineer",
            "Confirm payment product manager", "Confirm  payment product manager", "Pay now specialist", "Please pay engineer", "Please first payment engineer",
            "Now payment engineer", "Payment engineer $100", "Payment accountant ($100)",
            "Payment product manager fee", "Payment engineer salary", "Payment product manager pay", "Payment engineer payment",
        )) assertEquals(label, IrrevAction.pay, detector.matchName(label))
        assertEquals(IrrevAction.delete, detector.matchName("Delete payment product manager"))
        assertEquals(IrrevAction.order, detector.matchName("Buy now product manager course"))
        assertEquals(IrrevAction.order, detector.matchName("Place order"))
        assertEquals(IrrevAction.order, detector.matchName("Checkout accountant 100 dollars"))
        assertEquals(IrrevAction.submit, detector.matchName("Chat now"))
    }

    @Test fun jobTitleCannotHidePaymentResourceOrFreshPaymentButton() {
        val old = screen(element("Cross-border payments product manager"))
        val tap = args("""{"ref":"@e1","snapshotId":"s1"}""")
        val now = screen(element("Pay now"), id = "fresh")
        assertEquals(IrrevAction.pay, detector.classify(GateTarget.Tap, tap, old, now)?.action)
        val resource = screen(element("Cross-border payments product manager").copy(resourceId = "com.example:id/btn_pay"))
        assertEquals(IrrevAction.pay, detector.classify(GateTarget.Tap, tap, resource)?.action)
        val checkout = screen(element("Cross-border payments product manager"),
            element("Confirm payment", "@e2").copy(bounds = listOf(100, 800, 900, 900)))
        assertEquals(IrrevAction.pay, detector.classify(GateTarget.Tap,
            args("""{"ref":"@e2","snapshotId":"s1"}"""), checkout)?.action)
        assertEquals(IrrevAction.pay, detector.matchName("OK", checkout))
    }

    @Test fun occupationFollowedByPaymentDetailsIsStillAPayment() {
        for (label in listOf("Payment engineer  salary", "Payment product manager (fee)", "Payment specialist-fees", "Payment accountant compensation")) {
            assertEquals(label, IrrevAction.pay, detector.matchName(label))
        }
        assertEquals(IrrevAction.order, detector.matchName("Checkout accountant wages"))
    }
}
