package com.shlok.ezer.core.engine.safety.oldtests

import com.shlok.ezer.core.safety.gate.*
import com.shlok.ezer.core.engine.safety.gate.IrreversibleDetector

import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun el(
    ref: String, name: String, bounds: List<Int>, res: String? = null, clickable: Boolean = true,
    editable: Boolean = false, focused: Boolean = false, scrollable: Boolean = false, hint: Boolean = false,
) = UiElement(ref, if (editable) "edit" else "button", name, 0, 0, bounds, res, clickable, editable, scrollable, hint = hint, focused = focused)

private fun snap(vararg e: UiElement, id: String = "s1") = ScreenSnapshot(id, "com.chat", e.toList(), 1080, 2400)
private fun args(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

class IrreversibleDetectorTest {
    private val d = IrreversibleDetector

    @Test fun sendButton() {
        val s = snap(el("@e1", "Send", listOf(800, 900, 990, 990)), el("@e2", "Send (1)", listOf(0, 0, 100, 100)), el("@e3", "Confirm payment", listOf(0, 200, 100, 300)))
        assertEquals(Irreversible(IrrevAction.send, "Send"), d.classify("phone_tap", args("""{"ref":"@e1","snapshotId":"s1"}"""), s))
        assertEquals(IrrevAction.send, d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), s)?.action)
        assertEquals(IrrevAction.pay, d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), s)?.action)
        assertNull(d.matchName("Where is the photo I sent to my friend"))
        for ((w, a) in listOf("Delete" to IrrevAction.delete, "Leave group" to IrrevAction.delete, "Place order" to IrrevAction.order,
            "Buy now" to IrrevAction.order, "Send money" to IrrevAction.pay, "Confirm donation" to IrrevAction.pay, "Donate now" to IrrevAction.pay,
            "P ost" to IrrevAction.send, "Enroll" to IrrevAction.submit)) {
            assertEquals(w, a, d.matchName(w))
        }
    }

    @Test fun englishAndCoordinateTaps() {
        val s = snap(
            el("@e1", "", listOf(0, 0, 999, 999), clickable = false),
            el("@e2", "Place order", listOf(100, 800, 900, 900)),
            el("@e3", "Buy Now", listOf(100, 600, 900, 700)),
        )
        assertEquals(IrrevAction.order, d.classify("phone_tap", args("""{"x":500,"y":850}"""), s)?.action)
        assertEquals(IrrevAction.order, d.classify("phone_tap", args("""{"x":[400,600],"y":650}"""), s)?.action)
        assertNull(d.classify("phone_tap", args("""{"x":500,"y":300}"""), s))
        for ((w, a) in listOf("Send" to IrrevAction.send, "post" to IrrevAction.send, "Pay now" to IrrevAction.pay,
            "Donate now" to IrrevAction.pay, "Delete" to IrrevAction.delete, "Clear all" to IrrevAction.delete, "Checkout" to IrrevAction.order)) {
            assertEquals(w, a, d.matchName(w))
        }
        val r = snap(el("@e1", "", listOf(0, 0, 100, 100), res = "com.chat:id/btnSend"))
        assertEquals(IrrevAction.send, d.classify("phone_tap", args("""{"ref":"@e1","snapshotId":"s1"}"""), r)?.action)
    }

    @Test fun iconOnlyButtonFallsBackToTargetLabel() {
        val icon = snap(el("@e1", "", listOf(800, 900, 990, 990), res = "com.chat:id/iv_icon"))
        assertNull(d.classify("phone_tap", args("""{"x":900,"y":950}"""), icon))
        assertEquals(Irreversible(IrrevAction.send, "Send"), d.classify("phone_tap", args("""{"x":900,"y":950,"target":"Send"}"""), icon))
        val box = snap(el("@e1", "", listOf(800, 900, 990, 990)), el("@e2", "Delete", listOf(820, 920, 980, 980), clickable = false))
        assertEquals(IrrevAction.delete, d.classify("phone_tap", args("""{"ref":"@e1","snapshotId":"s1"}"""), box)?.action)
        assertEquals(IrrevAction.delete, d.classify("phone_tap", args("""{"x":1,"y":1,"target":"Delete"}"""), null)?.action)
        assertEquals(IrrevAction.send, d.classify("phone_tap", args("""{"ref":"@e9","snapshotId":"old","target":"Send"}"""), icon)?.action)
        assertTrue(d.unresolved("phone_tap", args("""{"ref":"@e1","snapshotId":"old"}"""), icon))
        assertTrue(d.unresolved("phone_tap", args("""{"x":1,"y":1}"""), null))
        assertFalse(d.unresolved("phone_tap", args("""{"x":900,"y":950}"""), icon))
    }

    @Test fun unnamedSpotJudgedByRowText() {
        val s = snap(
            el("@e1", "", listOf(0, 0, 999, 999), clickable = false),
            el("@e2", "Delete", listOf(800, 400, 990, 460), clickable = false),
            el("@e3", "", listOf(50, 400, 150, 460)),
            el("@e4", "Alex Chen", listOf(0, 600, 999, 660), clickable = false),
            el("@e5", "About deleted items", listOf(0, 0, 999, 300), clickable = false),
        )
        assertEquals(Irreversible(IrrevAction.delete, "Delete"), d.classify("phone_tap", args("""{"x":100,"y":430}"""), s))
        assertEquals(IrrevAction.delete, d.classify("phone_tap", args("""{"x":400,"y":430}"""), s)?.action)
        assertNull(d.classify("phone_tap", args("""{"x":400,"y":630}"""), s))
        assertNull(d.classify("phone_tap", args("""{"x":400,"y":200}"""), s))
        assertNull(d.classify("phone_tap", args("""{"x":500,"y":640}"""), s))
    }

    @Test fun contactAndApplyButtonsAreSubmissions() {
        for (w in listOf("Chat now", "Start chat", "Say hi", "Say hello", "One-click apply", "Send resume", "Submit resume", "Apply now", "Apply for this job", "Easy apply",
            "Contact recruiter", "Start chat", "Chat now >", "Say hi", "say  hello!", "Easy Apply", "Apply now", "Contact recruiter")) {
            assertEquals(w, IrrevAction.submit, d.matchName(w))
        }
        for (w in listOf("Continue chat", "Chatted", "Chat history", "Applied", "Application history", "Contact support", "Contact us", "Messages", "Direct messages", "Apply", "Apply for permission",
            "Apply", "Contact", "Contact us", "Message", "Messages", "What are some chat tips")) {
            assertNull(w, d.matchName(w))
        }
        val s = snap(el("@e1", "AI Agent engineer", listOf(300, 100, 999, 160), clickable = false), el("@e2", "Chat now", listOf(800, 180, 990, 230)),
            el("@e3", "Interested", listOf(600, 180, 780, 230)))
        assertEquals(Irreversible(IrrevAction.submit, "Chat now"), d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), s))
        assertNull(d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), s))
    }

    @Test fun submitOnlyExactMatch() {
        assertEquals(IrrevAction.submit, d.matchName("Submit"))
        assertEquals(IrrevAction.submit, d.matchName("Confirm submit"))
        assertEquals(IrrevAction.submit, d.matchName(" Submit "))
        assertNull(d.matchName("Submit search"))
        assertNull(d.matchName("Submitted"))
        val s = snap(el("@e1", "", listOf(0, 0, 100, 100), res = "com.x:id/search_submit"))
        assertNull(d.classify("phone_tap", args("""{"ref":"@e1","snapshotId":"s1"}"""), s))
    }

    @Test fun searchEnterIsNotSend() {
        val s = snap(el("@e1", "Search products", listOf(0, 0, 999, 100), res = "com.shop:id/search_input", editable = true))
        assertNull(d.classify("phone_type_text", args("""{"text":"Headphones","pressEnter":true}"""), s))
        assertNull(d.classify("phone_type_text", args("""{"text":"Headphones","pressEnter":true,"ref":"@e1","snapshotId":"s1"}"""), s))
        assertNull(d.classify("phone_press_key", args("""{"key":"KEYCODE_ENTER"}"""), s))
        val focusedSearch = snap(el("@e1", "Search", listOf(0, 0, 999, 100), editable = true, focused = true, hint = true), el("@e2", "Note", listOf(0, 200, 999, 300), editable = true))
        assertNull(d.classify("phone_press_key", args("""{"key":"66"}"""), focusedSearch))
    }

    @Test fun chatEnterIsSend() {
        val s = snap(el("@e1", "Say something...", listOf(0, 900, 800, 999), editable = true))
        assertEquals(IrrevAction.send, d.classify("phone_type_text", args("""{"text":"Hello","pressEnter":true}"""), s)?.action)
        assertNull(d.classify("phone_type_text", args("""{"text":"Hello"}"""), s))
        val r = snap(el("@e1", "", listOf(0, 900, 800, 999), res = "com.chat:id/chat_input", editable = true))
        assertEquals(IrrevAction.send, d.classify("phone_press_key", args("""{"key":"KEYCODE_ENTER"}"""), r)?.action)
        assertEquals(IrrevAction.send, d.classify("phone_type_text", args("""{"text":"hi","pressEnter":true,"ref":"@e1","snapshotId":"s1"}"""), r)?.action)
        assertNull(d.classify("phone_press_key", args("""{"key":"KEYCODE_DEL"}"""), r))
    }

    @Test fun readOnlyToolsNeverMatch() {
        val s = snap(el("@e1", "Send", listOf(0, 0, 999, 999)))
        for (t in listOf("phone_observe", "phone_list_elements", "phone_screenshot", "phone_list_apps", "phone_diagnose", "wait", "knowledge_search", "knowledge_read", "skill_search", "skill_read",
            "phone_back", "phone_clear_text", "phone_launch_app", "ask_user", "request_confirmation", "finish", "end_not_done")) {
            assertNull(t, d.classify(t, args("""{"ref":"@e1","snapshotId":"s1","x":500,"y":500,"target":"Send"}"""), s))
        }
    }

    @Test fun coordinateTapUsesFreshRead() {
        val old = snap(el("@e1", "+", listOf(800, 900, 990, 990)))
        val now = snap(el("@e1", "Send", listOf(800, 900, 990, 990)), id = "fresh")
        assertNull(d.classify("phone_tap", args("""{"x":900,"y":950}"""), old))
        assertEquals(IrrevAction.send, d.classify("phone_tap", args("""{"x":900,"y":950}"""), old, now)?.action)
        assertEquals(IrrevAction.send, d.classify("phone_tap", args("""{"ref":"@e1","snapshotId":"s1"}"""), old, now)?.action)
    }

    @Test fun activatingKeysAndFocus() {
        val plain = snap(el("@e1", "Note", listOf(0, 0, 999, 100), editable = true, focused = true))
        for (k in listOf("066", "KEYCODE_NUMPAD_ENTER", "23")) assertEquals(k, IrrevAction.send, d.classify("phone_press_key", args("""{"key":"$k"}"""), plain)?.action)
        assertNull("Space inside an input box is only typing", d.classify("phone_press_key", args("""{"key":"KEYCODE_SPACE"}"""), plain))
        assertEquals(IrrevAction.send, d.classify("phone_type_text", args("""{"text":"x","pressEnter":true}"""), plain)?.action)
        val button = snap(el("@e1", "Send", listOf(0, 0, 999, 100), focused = true))
        assertEquals(IrrevAction.send, d.classify("phone_press_key", args("""{"key":"KEYCODE_SPACE"}"""), button)?.action)
        assertEquals(IrrevAction.send, d.classify("phone_press_key", args("""{"key":"KEYCODE_DPAD_CENTER"}"""), button)?.action)
        assertNull(d.classify("phone_press_key", args("""{"key":"KEYCODE_ENTER"}"""), snap(el("@e1", "Back", listOf(0, 0, 999, 100), focused = true))))
        assertNotNull(d.classify("phone_press_key", args("""{"key":"KEYCODE_ENTER"}"""), snap(el("@e1", "Title", listOf(0, 0, 999, 100), clickable = false))))
        assertNotNull(d.classify("phone_press_key", args("""{"key":"KEYCODE_ENTER"}"""), null))
        assertNotNull(d.classify("phone_type_text", args("""{"text":"x","pressEnter":true}"""), snap(el("@e1", "Note", listOf(0, 0, 999, 100), editable = true))))
    }

    @Test fun wordMatchingExamples() {
        val hits = mapOf(
            "Delete chat history" to IrrevAction.delete, "Unsend" to IrrevAction.delete, "Forward to a friend" to IrrevAction.send,
            "Send gift" to IrrevAction.pay, "Request refund" to IrrevAction.submit, "Cancel order" to IrrevAction.submit, "Confirm receipt" to IrrevAction.submit,
            "Checkout (3)" to IrrevAction.order, "Pay with PayPal" to IrrevAction.pay, "Send message" to IrrevAction.send,
            "Post comment" to IrrevAction.send, "Delete conversation" to IrrevAction.delete, "DELETE" to IrrevAction.delete,
            "Comment" to IrrevAction.send, "Reply:" to IrrevAction.send, "Book now" to IrrevAction.submit, "Confirm enroll" to IrrevAction.submit,
            "Alex Chen Delete" to IrrevAction.delete,
        )
        for ((w, a) in hits) assertEquals(w, a, d.matchName(w))
        for (w in listOf("Comment (23)", "Replies 3", "PayPal", "Payment methods", "Payment settings", "Booking a doctor guide", "Postpone", "Sender", "Payment history",
            "Submit search", "OK", "OK", "This is a very long chat message that happens to mention the word delete")) {
            assertNull(w, d.matchName(w))
        }
        val dialog = snap(el("@e1", "Delete this message?", listOf(0, 300, 999, 400), clickable = false), el("@e2", "OK", listOf(500, 500, 999, 600)))
        assertEquals(IrrevAction.delete, d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), dialog)?.action)
        val sheet = snap(el("@e1", "You pay $ 39.90", listOf(0, 300, 999, 400), clickable = false), el("@e2", "Confirm", listOf(500, 500, 999, 600)))
        assertEquals(IrrevAction.order, d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), sheet)?.action)
        val plain = snap(el("@e1", "Saved", listOf(0, 300, 999, 400), clickable = false), el("@e2", "Done", listOf(500, 500, 999, 600)))
        assertNull(d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), plain))
        assertNull(d.classify("phone_tap", args("""{"ref":"@e1","snapshotId":"s1"}"""), snap(el("@e1", "", listOf(0, 0, 99, 99), res = "com.x:id/post_list"))))
    }

    @Test fun moreActionWordsAndCurrencyAmounts() {
        for ((w, a) in listOf("Remove" to IrrevAction.delete, "Confirm payment" to IrrevAction.pay, "Checkout" to IrrevAction.order, "Transfer money" to IrrevAction.pay,
            "Buy now" to IrrevAction.order, "Send" to IrrevAction.send, "Submit" to IrrevAction.submit, "Top up" to IrrevAction.pay)) {
            assertEquals(w, a, d.matchName(w))
        }
        for ((w, s) in listOf("Close account" to "Delete account", "Reply" to "Reply", "Publish" to "Publish", "Contact seller" to "Contact seller")) {
            assertNotNull(s, d.matchName(s))
            assertEquals(w, d.matchName(s), d.matchName(w))
        }
        assertNull(d.matchName("Paid"))
        assertNull(d.matchName("Purchase history"))
        for (amount in listOf("Total € 390", "Total $12.99", "US$12.99")) {
            val sheet = snap(el("@e1", amount, listOf(0, 300, 999, 400), clickable = false), el("@e2", "OK", listOf(500, 500, 999, 600)))
            assertEquals(amount, IrrevAction.order, d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), sheet)?.action)
        }
        val pay = snap(el("@e1", "Payment method", listOf(0, 300, 999, 360), clickable = false),
            el("@e2", "NT$390", listOf(0, 400, 999, 460), clickable = false), el("@e3", "Confirm", listOf(500, 600, 999, 700)))
        assertEquals(IrrevAction.pay, d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), pay)?.action)
        assertNotNull(d.paymentPage(pay))
    }

    @Test fun longHorizontalSwipeOnRowIsDelete() {
        val s = snap(el("@e1", "Alex Chen Yesterday", listOf(0, 300, 999, 400)), el("@e2", "", listOf(0, 0, 999, 999), clickable = false, scrollable = true))
        assertEquals(Irreversible(IrrevAction.delete, "swipe on Alex Chen Yesterday"),
            d.classify("phone_swipe", args("""{"startX":900,"startY":350,"endX":300,"endY":350}"""), null, s))
        assertNull("Too short", d.classify("phone_swipe", args("""{"startX":900,"startY":350,"endX":600,"endY":350}"""), null, s))
        assertNull("Vertical swipe", d.classify("phone_swipe", args("""{"startX":500,"startY":800,"endX":500,"endY":200}"""), null, s))
        assertNull("Not on the row", d.classify("phone_swipe", args("""{"startX":900,"startY":700,"endX":300,"endY":700}"""), null, s))
        assertEquals(IrrevAction.delete, d.classify("phone_scroll", args("""{"direction":"left","amount":5,"x":500,"y":350}"""), null, s)?.action)
        assertNull("The default distance is not long enough", d.classify("phone_scroll", args("""{"direction":"left","x":500,"y":350}"""), null, s))
        assertNull(d.classify("phone_scroll", args("""{"direction":"down","amount":10}"""), null, s))
    }

    @Test fun amountOverOrderPageIsOrderPayWordIsPay() {
        val s = snap(
            el("@e1", "Buy now", listOf(0, 900, 999, 999)),
            el("@e2", "¥25.00", listOf(0, 500, 999, 560), clickable = false),
            el("@e3", "Confirm", listOf(500, 600, 999, 700)),
        )
        assertEquals(IrrevAction.order, d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), s)?.action)
        val sheet = snap(
            el("@e1", "Pay", listOf(0, 300, 999, 360), clickable = false),
            el("@e2", "¥25.00", listOf(0, 400, 999, 460), clickable = false),
            el("@e3", "Confirm", listOf(500, 600, 999, 700)),
        )
        assertEquals(IrrevAction.pay, d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), sheet)?.action)
        val both = snap(el("@e1", "Delete", listOf(0, 0, 99, 99)), el("@e2", "Pay", listOf(0, 200, 99, 299)), el("@e3", "OK", listOf(500, 600, 999, 700)))
        assertEquals(IrrevAction.pay, d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), both)?.action)
        val del = snap(el("@e1", "Delete this product?", listOf(0, 300, 999, 400), clickable = false), el("@e2", "¥25.00", listOf(0, 0, 99, 99), clickable = false), el("@e3", "OK", listOf(500, 600, 999, 700)))
        assertEquals(IrrevAction.delete, d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), del)?.action)
    }

    @Test fun onlyPayingStepsAreOrders() {
        val free = snap(el("@e1", "Checkup Free", listOf(0, 300, 999, 400), clickable = false), el("@e2", "Book now", listOf(500, 900, 999, 999)))
        assertEquals(IrrevAction.submit, d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), free)?.action)
        val paid = snap(el("@e1", "Total $ 199", listOf(0, 300, 999, 400), clickable = false), el("@e2", "Book now", listOf(500, 900, 999, 999)))
        assertEquals(IrrevAction.order, d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), paid)?.action)
        val cancel = snap(el("@e1", "Amount due $ 39.90", listOf(0, 100, 999, 200), clickable = false),
            el("@e2", "Cancel order?", listOf(0, 300, 999, 400), clickable = false), el("@e3", "OK", listOf(500, 500, 999, 600)))
        assertEquals(IrrevAction.submit, d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), cancel)?.action)
    }

    @Test fun statusLabelsAreNotActions() {
        for (w in listOf("Awaiting payment", "Payment pending", "Payment successful", "Paid", "Refunds and support", "Purchase record", "Gift cards", "Payment details", "Deleted items list")) {
            assertNull(w, d.matchName(w))
        }
        for ((w, a) in listOf("Send gift" to IrrevAction.pay, "Gift money" to IrrevAction.pay, "Send cash" to IrrevAction.pay,
            "Request refund" to IrrevAction.submit, "Confirm payment" to IrrevAction.pay)) {
            assertEquals(w, a, d.matchName(w))
        }
        val tabs = snap(el("@e1", "Awaiting payment", listOf(0, 0, 99, 99)), el("@e2", "Confirm", listOf(500, 600, 999, 700)))
        assertNull(d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), tabs))
    }

    @Test fun searchFieldsRecognized() {
        val hinted = snap(UiElement("@e1", "edit", "iPhone 16 Pro", 0, 0, listOf(0, 50, 800, 120), "search_edit_frame", true, true, false, hint = true, focused = true))
        assertNull(d.classify("phone_press_key", args("""{"key":"KEYCODE_ENTER"}"""), hinted))
        val results = snap(el("@e1", "Headphones", listOf(0, 50, 800, 120), editable = true, focused = true), el("@e2", "Search", listOf(820, 60, 990, 110)))
        assertNull(d.classify("phone_type_text", args("""{"text":"Bluetooth earphones","pressEnter":true}"""), results))
        assertNull(d.classify("phone_press_key", args("""{"key":"66"}"""), results))
        val chat = snap(el("@e1", "Headphones", listOf(0, 900, 800, 999), editable = true, focused = true), el("@e2", "Search", listOf(820, 60, 990, 110)))
        assertEquals(IrrevAction.send, d.classify("phone_press_key", args("""{"key":"66"}"""), chat)?.action)
    }

    @Test fun swipeInsideCarouselIsNotDelete() {
        val s = snap(el("@e1", "Recommended New", listOf(0, 300, 999, 400)), el("@e2", "", listOf(0, 250, 999, 450), clickable = false, scrollable = true))
        assertNull(d.classify("phone_swipe", args("""{"startX":900,"startY":350,"endX":300,"endY":350}"""), null, s))
    }

    @Test fun searchWordsInTypedTextAreNotSearch() {
        val chat = snap(el("@e1", "Search for me", listOf(0, 900, 800, 999), editable = true, focused = true))
        assertEquals(IrrevAction.send, d.classify("phone_press_key", args("""{"key":"KEYCODE_ENTER"}"""), chat)?.action)
        val en = snap(el("@e1", "research this", listOf(0, 900, 800, 999), editable = true, focused = true))
        assertEquals(IrrevAction.send, d.classify("phone_type_text", args("""{"text":" please","pressEnter":true}"""), en)?.action)
        val hinted = snap(el("@e1", "Search products", listOf(0, 0, 999, 100), editable = true, focused = true, hint = true))
        assertNull(d.classify("phone_press_key", args("""{"key":"KEYCODE_ENTER"}"""), hinted))
    }

    @Test fun amountsInsideScrollablesAreNotContext() {
        val filter = snap(
            el("@e1", "", listOf(0, 200, 999, 800), clickable = false, scrollable = true),
            el("@e2", "¥0-50", listOf(0, 250, 999, 300)),
            el("@e3", "¥50-100", listOf(0, 320, 999, 370)),
            el("@e4", "OK", listOf(500, 850, 999, 950)),
        )
        assertNull(d.classify("phone_tap", args("""{"ref":"@e4","snapshotId":"s1"}"""), filter))
        val sizes = snap(
            el("@e1", "", listOf(0, 0, 999, 700), clickable = false, scrollable = true),
            el("@e2", "¥99.00", listOf(0, 100, 999, 160), clickable = false),
            el("@e3", "Buy now", listOf(0, 900, 999, 999)),
            el("@e4", "OK", listOf(500, 750, 999, 850)),
        )
        assertEquals(IrrevAction.order, d.classify("phone_tap", args("""{"ref":"@e4","snapshotId":"s1"}"""), sizes)?.action)
        assertTrue(d.classify("phone_tap", args("""{"ref":"@e4","snapshotId":"s1"}"""), sizes)?.action != IrrevAction.pay)
    }

    @Test fun sheetInsideScrollableStillHasContext() {
        val sheet = snap(
            el("@e0", "", listOf(0, 0, 999, 999), clickable = false, scrollable = true),
            el("@e1", "You pay $ 39.90", listOf(0, 300, 999, 400), clickable = false),
            el("@e2", "Confirm", listOf(500, 500, 999, 600)),
        )
        assertEquals(IrrevAction.order, d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), sheet)?.action)
        val plainPrice = snap(
            el("@e0", "", listOf(0, 0, 999, 999), clickable = false, scrollable = true),
            el("@e1", "¥ 39.90", listOf(0, 300, 999, 400), clickable = false),
            el("@e2", "Confirm", listOf(500, 500, 999, 600)),
        )
        assertNotNull(d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), plainPrice))
        val total = snap(
            el("@e0", "", listOf(0, 0, 999, 800), clickable = false, scrollable = true),
            el("@e1", "Total $88", listOf(0, 300, 999, 400), clickable = false),
            el("@e2", "OK", listOf(500, 850, 999, 950)),
        )
        assertEquals(IrrevAction.order, d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), total)?.action)
    }

    @Test fun paySheetWordingWithAmountIsPay() {
        fun sheet(word: String) = snap(
            el("@e1", "¥25.00", listOf(0, 600, 999, 660), clickable = false),
            el("@e2", word, listOf(0, 700, 999, 760), clickable = false),
            el("@e3", "Confirm", listOf(500, 850, 999, 950)),
        )
        for (w in listOf("Payment methods", "Payment method", "PayPal", "Balance", "Account balance", "Chase debit card (1234)", "Pay with", "One-tap payment is on", "Use fingerprint", "Enter payment password",
            "Pay with card", "Payment method", "Checkout total", "This amount will be paid to the merchant from your account to complete the order")) {
            assertEquals(w, IrrevAction.pay, d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), sheet(w))?.action)
        }
        for (w in listOf("Pay with", "Pay bill", "Recharge", "Withdraw", "Cash out", "Tip", "Add funds")) assertEquals(w, IrrevAction.pay, d.matchName(w))
        for (w in listOf("Awaiting payment", "Top-up history", "Withdraw details")) assertNull(w, d.matchName(w))
        val noAmount = snap(el("@e1", "Balance", listOf(0, 400, 999, 460), clickable = false), el("@e2", "Confirm", listOf(500, 600, 999, 700)))
        assertNull(d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), noAmount))
    }

    @Test fun searchResourceIdOnWordBoundary() {
        val research = snap(el("@e1", "", listOf(0, 900, 800, 999), res = "com.x:id/research_input", editable = true, focused = true))
        assertEquals(IrrevAction.send, d.classify("phone_press_key", args("""{"key":"KEYCODE_ENTER"}"""), research)?.action)
        val camel = snap(el("@e1", "", listOf(0, 0, 800, 99), res = "com.x:id/etSearch", editable = true, focused = true))
        assertNull(d.classify("phone_press_key", args("""{"key":"KEYCODE_ENTER"}"""), camel))
    }

    @Test fun splitAmountRowIsContext() {
        fun row(scrolled: Boolean) = snap(
            *listOfNotNull(
                if (scrolled) el("@e0", "", listOf(0, 0, 999, 999), clickable = false, scrollable = true) else null,
                el("@e1", "You pay", listOf(0, 700, 200, 760), clickable = false),
                el("@e2", "¥", listOf(210, 700, 240, 760), clickable = false),
                el("@e3", "39.90", listOf(250, 700, 400, 760), clickable = false),
                el("@e4", "Confirm", listOf(500, 850, 999, 950)),
            ).toTypedArray(),
        )
        assertNotNull(d.classify("phone_tap", args("""{"ref":"@e4","snapshotId":"s1"}"""), row(false)))
        assertNotNull(d.classify("phone_tap", args("""{"ref":"@e4","snapshotId":"s1"}"""), row(true)))
        val noLabel = snap(
            el("@e2", "¥", listOf(210, 700, 240, 760), clickable = false),
            el("@e3", "39.90", listOf(250, 700, 400, 760), clickable = false),
            el("@e4", "Confirm", listOf(500, 850, 999, 950)),
        )
        assertNotNull(d.classify("phone_tap", args("""{"ref":"@e4","snapshotId":"s1"}"""), noLabel))
    }

    @Test fun paymentOptionAdsAreNotPaySheets() {
        val picker = snap(
            el("@e1", "Buy now, pay later", listOf(0, 600, 999, 660), clickable = false),
            el("@e2", "¥99.00", listOf(0, 700, 999, 760), clickable = false),
            el("@e3", "OK", listOf(500, 850, 999, 950)),
        )
        assertEquals(IrrevAction.order, d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), picker)?.action)
        val cod = snap(
            el("@e1", "Cash on delivery", listOf(0, 300, 999, 360), clickable = false),
            el("@e2", "¥99.00", listOf(0, 200, 999, 260), clickable = false),
            el("@e3", "OK", listOf(500, 850, 999, 950)),
        )
        assertTrue(d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), cod)?.action != IrrevAction.pay)
        val page = snap(
            el("@e1", "Account balance", listOf(0, 100, 999, 160), clickable = false),
            el("@e2", "¥99.00", listOf(0, 200, 999, 260), clickable = false),
            el("@e3", "OK", listOf(500, 850, 999, 950)),
        )
        assertTrue(d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), page)?.action != IrrevAction.pay)
        for (w in listOf("Recharge center", "Phone recharge", "Utility bills", "Dining deals", "Payment code", "Withdraw entry")) assertNull(w, d.matchName(w))
        for (w in listOf("Top up now", "Confirm donate", "Pay bill now", "Recharge")) assertEquals(w, IrrevAction.pay, d.matchName(w))
    }

    @Test fun editingTextInAFieldIsNeverIrreversible() {
        val field = el("@e1", "How to recover deleted chat history", listOf(100, 100, 800, 160), editable = true)
        val s = snap(
            field,
            el("@e2", "Clear all", listOf(810, 100, 880, 160)),
            el("@e3", "", listOf(740, 110, 790, 150), res = "com.app:id/iv_clear"),
            el("@e4", "Search", listOf(890, 100, 990, 160)),
            el("@e5", "Clear all", listOf(100, 900, 300, 960)),
            el("@e6", "", listOf(700, 110, 735, 150)),
        )
        for (ref in listOf("@e1", "@e2", "@e3", "@e6")) {
            assertNull(ref, d.classify("phone_tap", args("""{"ref":"$ref","snapshotId":"s1","target":"Clear search box"}"""), s))
        }
        assertNull(d.classify("phone_tap", args("""{"x":845,"y":130}"""), s))
        assertFalse(d.needsCheck("phone_clear_text", args("""{"ref":"@e1","snapshotId":"s1"}""")))
        assertNull(d.classify("phone_type_text", args("""{"ref":"@e1","snapshotId":"s1","text":"Delete"}"""), s))
        assertEquals(IrrevAction.delete, d.classify("phone_tap", args("""{"ref":"@e5","snapshotId":"s1"}"""), s)?.action)
    }

    @Test fun namedSendInsideAnEditorStillCounts() {
        val s = snap(el("@e1", "", listOf(0, 800, 999, 990), editable = true), el("@e2", "Send", listOf(850, 900, 990, 980)),
            el("@e3", "", listOf(700, 900, 840, 980), res = "com.app:id/btn_send"))
        assertEquals(IrrevAction.send, d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), s)?.action)
        assertEquals(IrrevAction.send, d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), s)?.action)
    }

    @Test fun browserInteractKeysAndDrags() {
        val tool = "web_interact"
        val s = snap(
            el("@e1", "Comments", listOf(0, 100, 999, 200), editable = true, focused = true),
            el("@e2", "Delete", listOf(800, 900, 990, 990)),
            el("@e3", "Swipe to pay", listOf(0, 500, 999, 600)),
            el("@e4", "Card", listOf(0, 300, 999, 400)),
        )
        for (k in listOf("Enter", "Control+Enter", "Shift+Return")) {
            assertTrue(k, d.needsCheck(tool, args("""{"action":"key","key":"$k"}""")))
            assertEquals(k, IrrevAction.send, d.classify(tool, args("""{"action":"key","key":"$k"}"""), s)?.action)
        }
        assertTrue(d.needsCheck(tool, args("""{"action":"key","key":"Space"}""")))
        assertNull(d.classify(tool, args("""{"action":"key","key":"Space"}"""), s))
        val onButton = snap(el("@e2", "Delete", listOf(800, 900, 990, 990), focused = true))
        assertEquals(IrrevAction.delete, d.classify(tool, args("""{"action":"key","key":"Space"}"""), onButton)?.action)
        for (k in listOf("Shift+Space", "Control+Space", "Control+Enter")) {
            val a = args("""{"action":"key","key":"$k"}""")
            assertTrue(k, d.needsCheck(tool, a))
            assertEquals(k, IrrevAction.delete, d.classify(tool, a, onButton)?.action)
        }
        assertNull(d.classify(tool, args("""{"action":"key","key":"Shift+Space"}"""), s))
        for (k in listOf("Tab", "Shift+Tab", "Escape", "ArrowDown", "End")) {
            assertNull(k, d.classify(tool, args("""{"action":"key","key":"$k"}"""), onButton))
        }
        for (k in listOf("Tab", "Escape", "Control+A", "ArrowDown", "d", "Backspace", "Delete", "Control+D")) {
            assertNull(k, d.classify(tool, args("""{"action":"key","key":"$k"}"""), s))
        }
        assertFalse(d.needsCheck(tool, args("""{"action":"key","key":"bogus"}""")))
    }

    @Test fun browserInteractSelectionKeysJudgedByTheControl() {
        val tool = "web_interact"
        fun ui(ref: String, role: String, name: String, b: List<Int>, focused: Boolean = false) =
            UiElement(ref, role, name, 0, 0, b, null, true, false, false, focused = focused)
        val list = snap(
            ui("@e1", "listbox", "Action", listOf(0, 100, 999, 400), focused = true),
            ui("@e2", "option", "Archive", listOf(0, 100, 999, 200)),
            ui("@e3", "option", "Delete", listOf(0, 200, 999, 300)),
        )
        val radios = snap(
            ui("@e1", "radio", "Standard delivery", listOf(0, 100, 500, 200), focused = true),
            ui("@e2", "radio", "Pay now", listOf(500, 100, 999, 200)),
        )
        val city = snap(ui("@e1", "combobox", "City", listOf(0, 100, 999, 200), focused = true), ui("@e2", "button", "Delete", listOf(0, 500, 999, 600)))
        val button = snap(ui("@e1", "button", "Delete", listOf(0, 100, 999, 200), focused = true))
        for (k in listOf("ArrowDown", "ArrowUp", "Home", "End", "PageDown", "d", "Shift+D")) {
            val a = args("""{"action":"key","key":"$k"}""")
            assertEquals(k, IrrevAction.delete, d.classify(tool, a, list)?.action)
            assertEquals(k, IrrevAction.pay, d.classify(tool, a, radios)?.action)
            assertNull(k, d.classify(tool, a, city))
        }
        for (k in listOf("ArrowDown", "ArrowUp", "Home", "End", "PageDown")) assertNull(k, d.classify(tool, args("""{"action":"key","key":"$k"}"""), button))
        for (k in listOf("Tab", "Escape", "Control+D")) assertNull(k, d.classify(tool, args("""{"action":"key","key":"$k"}"""), list))
    }

    @Test fun browserInteractCommandKeys() {
        val tool = "web_interact"
        fun ui(ref: String, name: String, b: List<Int>, focused: Boolean = false, keys: List<String> = emptyList()) =
            UiElement(ref, "button", name, 0, 0, b, null, true, false, false, focused = focused, keyShortcuts = keys)
        fun hit(k: String, s: ScreenSnapshot) = d.classify(tool, args("""{"action":"key","key":"$k"}"""), s)
        val onTrash = snap(ui("@e1", "Delete", listOf(0, 0, 999, 100), focused = true))
        val onCard = snap(ui("@e1", "Card", listOf(0, 0, 999, 100), focused = true))
        for (k in listOf("Delete", "Backspace", "d", "7", "Shift+D", "Control+D", "Alt+1", "Meta+Shift+K")) {
            assertTrue(k, d.needsCheck(tool, args("""{"action":"key","key":"$k"}""")))
            assertEquals(k, IrrevAction.delete, hit(k, onTrash)?.action)
            assertNull(k, hit(k, onCard))
        }
        val page = snap(ui("@e1", "Card", listOf(0, 0, 999, 100)))
        assertEquals(Irreversible(IrrevAction.delete, "Delete: focus unknown"), hit("Delete", page))
        assertEquals(IrrevAction.delete, hit("Backspace", page)?.action)
        for (k in listOf("d", "Control+K", "Alt+s")) assertNull(k, hit(k, page))
        val declared = snap(
            ui("@e1", "Delete mail", listOf(0, 0, 999, 100), keys = listOf("Control+Shift+K", "#")),
            ui("@e2", "Send", listOf(0, 200, 999, 300), keys = listOf("Alt+s")),
            ui("@e3", "Refresh", listOf(0, 400, 999, 500), keys = listOf("r")),
        )
        assertEquals(IrrevAction.delete, hit("Shift+Control+K", declared)?.action)
        assertNull(hit("Control+K", declared))
        assertEquals(IrrevAction.send, hit("Alt+S", declared)?.action)
        assertNull(hit("r", declared))
        val focusedElsewhere = snap(ui("@e1", "Card", listOf(0, 0, 999, 100), focused = true), ui("@e2", "Send", listOf(0, 200, 999, 300), keys = listOf("Alt+s")))
        assertEquals(IrrevAction.send, hit("Alt+s", focusedElsewhere)?.action)
    }

    @Test fun browserInteractDragsAndSelects() {
        val tool = "web_interact"
        val s = snap(
            el("@e1", "Comments", listOf(0, 100, 999, 200), editable = true, focused = true),
            el("@e2", "Delete", listOf(800, 900, 990, 990)),
            el("@e3", "Swipe to pay", listOf(0, 500, 999, 600)),
            el("@e4", "Card", listOf(0, 300, 999, 400)),
        )
        assertEquals(Irreversible(IrrevAction.delete, "drag:Delete"),
            d.classify(tool, args("""{"action":"drag","ref":"@e4","snapshotId":"s1","toRef":"@e2"}"""), s))
        assertEquals(IrrevAction.pay, d.classify(tool, args("""{"action":"drag","ref":"@e3","snapshotId":"s1","toX":990,"toY":550}"""), s)?.action)
        assertEquals(IrrevAction.delete, d.classify(tool, args("""{"action":"drag","x":500,"y":350,"toX":900,"toY":950}"""), s)?.action)
        assertNull(d.classify(tool, args("""{"action":"drag","ref":"@e4","snapshotId":"s1","toX":500,"toY":700}"""), s))
        assertFalse(d.needsCheck(tool, args("""{"action":"hover","ref":"@e2","snapshotId":"s1"}""")))
        val form = snap(el("@e1", "City", listOf(0, 100, 999, 200)), el("@e2", "Submission method", listOf(0, 300, 999, 400)), el("@e3", "Delete", listOf(0, 500, 999, 600)))
        assertTrue(d.needsCheck(tool, args("""{"action":"select","ref":"@e1","snapshotId":"s1","option":"Berlin"}""")))
        assertNull(d.classify(tool, args("""{"action":"select","ref":"@e1","snapshotId":"s1","option":"Berlin"}"""), form))
        assertEquals(Irreversible(IrrevAction.delete, "option:Delete account"),
            d.classify(tool, args("""{"action":"select","ref":"@e1","snapshotId":"s1","option":"Delete account"}"""), form))
        assertEquals(IrrevAction.delete, d.classify(tool, args("""{"action":"select","ref":"@e3","snapshotId":"s1","option":"x"}"""), form)?.action)
    }

    @Test fun commonEnglishLabelsAreIrreversible() {
        for ((w, a) in listOf("Confirm payment" to IrrevAction.pay, "Make a payment" to IrrevAction.pay, "Pay now" to IrrevAction.pay, "Pay $25.00" to IrrevAction.pay,
            "Confirm and pay" to IrrevAction.pay, "Transfer" to IrrevAction.pay, "Confirm transfer" to IrrevAction.pay, "Transfer now" to IrrevAction.pay,
            "Transfer $50 to Sam" to IrrevAction.pay, "Transfer funds" to IrrevAction.pay, "Send money" to IrrevAction.pay,
            "Place order" to IrrevAction.order, "Place your order" to IrrevAction.order, "Buy with Google Pay" to IrrevAction.order,
            "Proceed to checkout" to IrrevAction.order, "Complete purchase" to IrrevAction.order, "Yes, cancel my order" to IrrevAction.submit,
            "Delete account" to IrrevAction.delete, "Permanently delete account" to IrrevAction.delete, "Close my account" to IrrevAction.delete,
            "Send" to IrrevAction.send, "Send now" to IrrevAction.send)) {
            assertEquals(w, a, d.matchName(w))
        }
        for (w in listOf("Payment method", "Payment history", "Google Pay", "File transfer", "Transfer files", "Transfer history", "Order history",
            "Sender", "Sending", "Posts", "Postal code", "Publisher", "Deleted", "Recently deleted", "Looking forward to it", "Fast forward", "Paid")) {
            assertNull(w, d.matchName(w))
        }
    }

    @Test fun fullEnglishDialogQuestionsGiveTheButtonItsMeaning() {
        fun hit(question: String, button: String) = d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""),
            snap(el("@e1", question, listOf(0, 300, 999, 400), clickable = false), el("@e2", button, listOf(500, 500, 999, 600))))?.action
        for (button in listOf("OK", "Yes", "Confirm")) {
            assertEquals(button, IrrevAction.delete, hit("Are you sure you want to delete this conversation?", button))
            assertEquals(button, IrrevAction.delete, hit("Delete history?", button))
            assertEquals(button, IrrevAction.delete, hit("Delete chat? This permanently removes every message in it from this device and from all of your other devices.", button))
            assertEquals(button, IrrevAction.submit, hit("Do you want to cancel your order?", button))
            assertNull(button, hit("Your changes were saved", button))
        }
    }

    @Test fun rupeesWrittenAsLettersAreAmounts() {
        for (amount in listOf("Rs. 499", "Rs 499", "INR 499", "₹1,23,456", "AmountRs.499")) {
            val sheet = snap(el("@e1", "UPI", listOf(0, 300, 999, 360), clickable = false),
                el("@e2", amount, listOf(0, 400, 999, 460), clickable = false), el("@e3", "Confirm", listOf(500, 600, 999, 700)))
            assertEquals(amount, IrrevAction.pay, d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), sheet)?.action)
        }
        for (text in listOf("Open hours 5", "Errs 12")) {
            val page = snap(el("@e1", text, listOf(0, 300, 999, 360), clickable = false), el("@e3", "Confirm", listOf(500, 600, 999, 700)))
            assertNull(text, d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), page))
        }
    }

    @Test fun swipingAPayButtonIsPaying() {
        val swipe = args("""{"startX":80,"startY":850,"endX":900,"endY":850}""")
        fun page(label: String, vararg more: UiElement) = snap(el("@e1", label, listOf(200, 820, 900, 880), clickable = false),
            el("@e2", "", listOf(40, 820, 140, 880)), *more)
        assertEquals(IrrevAction.pay, d.classify("phone_swipe", swipe, null, page("Swipe to pay ₹500"))?.action)
        assertEquals(IrrevAction.order, d.classify("phone_swipe", swipe, null, page("Slide to place order"))?.action)
        val sheet = arrayOf(el("@e3", "UPI", listOf(0, 300, 999, 360), clickable = false), el("@e4", "₹500", listOf(0, 400, 999, 460), clickable = false))
        assertEquals(IrrevAction.pay, d.classify("phone_swipe", swipe, null, page("Slide to confirm", *sheet))?.action)
        assertNull(d.classify("phone_swipe", swipe, null, page("Swipe to see more")))
        assertNull(d.classify("phone_swipe", swipe, null, page("Pay in easy steps")))
    }
}
