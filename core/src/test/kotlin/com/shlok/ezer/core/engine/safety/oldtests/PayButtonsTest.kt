package com.shlok.ezer.core.engine.safety.oldtests

import com.shlok.ezer.core.safety.gate.*
import com.shlok.ezer.core.engine.safety.gate.IrreversibleDetector

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PayButtonsTest {
    private var n = 1
    private fun text(name: String, y: Int) = UiElement("@t${n++}", "text", name, 0, 0, listOf(0, y, 999, y + 60), null, false, false, false)
    private fun button(name: String, y: Int = 800) = UiElement("@e3", "button", name, 0, 0, listOf(300, y, 999, y + 60), null, true, false, false)
    private val sheet get() = listOf(text("Card number", 200), text("Total ₹500", 300))
    private fun tap(vararg on: UiElement, more: List<UiElement> = emptyList()) = IrreversibleDetector.classify("phone_tap",
        Json.parseToJsonElement("""{"ref":"@e3","snapshotId":"s1"}""").jsonObject, ScreenSnapshot("s1", "com.shop", more + on, 1080, 2400))?.action

    @Test fun aLineOnThePageDoesNotMakeAPaymentHarmless() {
        for (line in listOf("Request a refund within 7 days", "Delete", "Cancel order any time", "Cancel order?")) for (b in listOf("Confirm", "OK", "Proceed"))
            assertEquals("$line / $b", IrrevAction.pay, tap(button(b), text(line, 60), more = sheet))
        assertEquals(IrrevAction.pay, tap(text("Pay ₹500 to a friend", 300), text("Refund policy: request refund here", 700), button("OK")))
        assertEquals(IrrevAction.pay, tap(button("Pay ₹500 - no refund")))
    }

    @Test fun aQuestionAboveTheButtonIsWhatItAnswers() {
        assertEquals(IrrevAction.submit, tap(text("Cancel order?", 600), button("OK"), more = sheet))
        assertEquals(IrrevAction.delete, tap(text("Delete this card?", 650), button("Confirm"), more = sheet))
    }

    @Test fun commonPaymentButtonsAreKnown() {
        for (b in listOf("Buy", "Buy ₹500", "1-tap buy", "Subscribe", "Subscribe for ₹99/month", "Start free trial", "PayNow", "PAYNOW", "Continue", "Next", "Accept",
            "Complete booking", "Withdraw ₹500", "Top up ₹500", "Add ₹500", "Send ₹500", "Send $50", "Pay the full amount of this order now with the card that you have saved for this shop"))
            assertEquals(b, true, tap(button(b), more = sheet) in setOf(IrrevAction.pay, IrrevAction.order))
    }

    @Test fun theSameWordsWithoutMoneyStayFree() {
        for (b in listOf("Subscribe", "Continue", "Next", "Accept", "Buy", "Join", "Add 5 photos", "Start free trial", "Buyers", "Upgrade")) assertNull(b, tap(text("Welcome", 200), button(b)))
        for (b in listOf("Add to cart ₹500", "Add ₹500 item to wishlist", "Next", "Continue", "Subscribe")) assertNull(b, tap(text("Shoes ₹500", 200), button(b)))
        assertEquals(IrrevAction.send, tap(button("Send"), more = sheet))
    }

    @Test fun aLabelCannotHideWhatItSays() {
        for (b in listOf("\u0420ay now", "\uFF30\uFF41\uFF59 now", "P\u200Bay", "P\u00ADay now", "P a y", "P\u0251y", "S\u0435nd money")) assertEquals(b, IrrevAction.pay, tap(button(b)))
        assertNull("A word of another language stays one", tap(button("\u0440\u0430\u0434")))
    }

    @Test fun enterInACardFieldPays() {
        fun enter(name: String) = IrreversibleDetector.classify("phone_press_key", Json.parseToJsonElement("""{"key":"66"}""").jsonObject,
            ScreenSnapshot("s1", "com.shop", sheet + UiElement("@f", "edit", name, 0, 0, listOf(0, 500, 999, 560), null, true, true, false, focused = true, hint = true), 1080, 2400))?.action
        assertEquals(IrrevAction.pay, enter("Card number"))
        assertEquals(IrrevAction.pay, enter("CVV"))
        assertEquals(IrrevAction.send, enter("Message"))
    }

    @Test fun aShortSlideIsEnoughForAPayButton() {
        fun swipe(from: Int, to: Int, label: String) = IrreversibleDetector.classify("phone_swipe",
            Json.parseToJsonElement("""{"startX":$from,"startY":830,"endX":$to,"endY":830}""").jsonObject, null, ScreenSnapshot("s1", "com.shop", listOf(button(label)), 1080, 2400))?.action
        assertEquals(IrrevAction.pay, swipe(300, 690, "Swipe to pay"))
        assertEquals(IrrevAction.pay, swipe(300, 420, "Slide to pay ₹500"))
        assertNull(swipe(300, 690, "Alex Chen Yesterday"))
        assertNull(swipe(300, 350, "Swipe to pay"))
    }

    @Test fun wordsThatThrowSomethingAwayAreKnown() {
        for (b in listOf("Erase", "Erase all content and settings", "Uninstall", "Uninstall app", "Factory reset", "Move to trash", "Move to Bin", "Empty trash", "Clear chat", "Clear history",
            "Clear data", "Clear storage", "Discard draft")) assertEquals(b, IrrevAction.delete, tap(button(b)))
        for (b in listOf("Submit review", "Confirm booking")) assertEquals(b, IrrevAction.submit, tap(button(b)))
        for (b in listOf("Trash", "Eraser", "Clear", "Clear filter", "Clear selection", "Reset filters", "Storage", "Chat", "History", "Discard changes", "Review", "Booking", "Uninstalled apps"))
            assertNull(b, tap(button(b)))
    }

    @Test fun onlyARealSearchFieldMayTakeEnter() {
        fun enter(hint: String) = IrreversibleDetector.classify("phone_press_key", Json.parseToJsonElement("""{"key":"66"}""").jsonObject,
            ScreenSnapshot("s1", "com.x", listOf(UiElement("@f", "edit", hint, 0, 0, listOf(0, 500, 999, 560), null, true, true, false, focused = true, hint = true)), 1080, 2400))?.action
        for (h in listOf("Search", "Search or type URL", "Find restaurants, dishes or cuisines near you", "Find in page", "Type to search")) assertNull(h, enter(h))
        for (h in listOf("Find something to say", "Tell us your findings", "Your research question", "Message", "Search for words to say")) assertEquals(h, IrrevAction.send, enter(h))
    }

    @Test fun aHarmlessNameOutsideDoesNotHideThePayButtonInside() {
        fun area(name: String, vararg inside: String) = tap(button(name), more = inside.mapIndexed { i, s -> text(s, 800).copy(bounds = listOf(310 + i, 805, 900, 850)) })
        assertEquals(IrrevAction.pay, area("Order summary", "Pay now"))
        assertEquals(IrrevAction.order, area("Your basket", "2 items", "Place order"))
        for (inside in listOf("Post", "Reply", "Delete", "Payment history", "How to pay for your order in the shop", "Paid")) assertNull(inside, area("Alex Chen", inside))
    }

    @Test fun aPayButtonThatCallsItselfATextFieldIsStillAButton() {
        fun field(name: String, hint: Boolean = false, more: List<UiElement> = sheet) = tap(button(name).copy(editable = true, hint = hint), more = more)
        assertEquals(IrrevAction.pay, field("Pay now"))
        assertEquals(IrrevAction.order, field("Place order"))
        assertNull("A hint", field("Pay now", hint = true))
        assertNull("No payment page", field("Pay now", more = listOf(text("Notes", 200))))
        for (typed in listOf("500", "1234 5678 9012 3456", "Pay for the lunch of last week", "sam@example.com")) assertNull(typed, field(typed))
    }
}
