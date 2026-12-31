package com.shlok.ezer.core.engine.safety.oldtests

import com.shlok.ezer.core.safety.gate.*
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate

import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.core.testing.verb

class ConfirmationGateTest {
    private fun req(action: IrrevAction, app: String, target: String = "Alex Chen", content: String = "See you tomorrow") =
        ConfirmationRequest(action, target, content, "¥25", app)
    private fun hit(action: IrrevAction) = Irreversible(action, "x")
    private fun el(name: String, editable: Boolean = false, top: Int = 0) =
        UiElement("@e1", "v", name, 0, 0, listOf(0, top, 999, top + 60), null, true, editable, false)
    
    private fun chat(app: String = "com.a", typed: String = "See you tomorrow", peer: String = "Alex Chen", vararg more: UiElement) =
        ScreenSnapshot("s", app, listOf(el(peer, top = 30), el("¥25", top = 800), el(typed, editable = true, top = 900), el("Send", top = 900)) + more, 1080, 2400)

    private fun approved(r: ConfirmationRequest, step: Int = 1) = ConfirmationGate().apply {
        assertEquals(DeclareResult.Pending, declare(r, r.app)); decide(true, step)
    }

    @Test fun approvalIsSingleUseAndScoped() {
        val g = approved(req(IrrevAction.send, "com.a"))
        assertEquals(Permit.Allowed, g.permits(hit(IrrevAction.send), chat(), 2))
        assertEquals(Permit.NoGrant, g.permits(hit(IrrevAction.send), chat(), 2))
        val kind = approved(req(IrrevAction.send, "com.a"))
        assertTrue(kind.permits(hit(IrrevAction.delete), chat(), 2) is Permit.Mismatch)
        assertEquals(Permit.NoGrant, kind.permits(hit(IrrevAction.send), chat(), 2))
        assertTrue(approved(req(IrrevAction.send, "com.a")).permits(hit(IrrevAction.send), chat(app = "com.b"), 2) is Permit.Mismatch)
        assertTrue(approved(req(IrrevAction.send, "com.a")).permits(hit(IrrevAction.send), null, 2) is Permit.Mismatch)
    }

    @Test fun nonPayableAmountsDoNotCauseApprovalMismatchLoops() {
        val page = ScreenSnapshot("s", "com.a", listOf(
            el("Sample recipient", top = 200), el("$150-200/day", top = 280), el("Submit", top = 900),
        ), 1080, 2400)
        fun request(amount: String?) = ConfirmationRequest(IrrevAction.submit, "Sample recipient", "Submit application", amount, "com.a")
        val hit = Irreversible(IrrevAction.submit, "Submit")
        for (amount in listOf("$150-200/day", "150", "$200", null)) {
            val gate = approved(request(amount))
            assertEquals(amount ?: "none", Permit.Allowed, gate.permits(hit, page, 2))
            assertEquals(amount ?: "none", Permit.NoGrant, gate.permits(hit, page, 2))
        }
        val due = page.copy(elements = page.elements + el("Total $25", top = 800))
        assertTrue(approved(request(null)).permits(hit, due, 2) is Permit.Mismatch)
        assertTrue(approved(request("$150-200/day")).permits(hit, due, 2) is Permit.Mismatch)
        assertEquals(Permit.Allowed, approved(request("$25")).permits(hit, due, 2))
    }

    @Test fun contactButtonApprovalChecksTargetOnScreen() {
        val page = ScreenSnapshot("s", "www.jobs.example", listOf(el("Product manager · Some company", top = 400), el("¥25", top = 430), el("Chat now", top = 460)), 1080, 2400)
        val r = req(IrrevAction.submit, "www.jobs.example", target = "Product manager", content = "Tap Chat now to send the preset greeting")
        assertEquals(Permit.Allowed, approved(r).permits(hit(IrrevAction.submit), page, 2))
        assertTrue(approved(r.copy(target = "Operations specialist")).permits(hit(IrrevAction.submit), page, 2) is Permit.Mismatch)
    }

    @Test fun declineGrantsNothing() {
        val g = ConfirmationGate()
        g.declare(req(IrrevAction.send, "com.a"), "com.a")
        g.decide(false)
        assertEquals(Permit.NoGrant, g.permits(hit(IrrevAction.send), chat(), 1))
        g.decide(true)
        assertEquals(Permit.NoGrant, g.permits(hit(IrrevAction.send), chat(), 1))
    }

    @Test fun mismatchWhenForegroundDiffers() {
        val g = ConfirmationGate()
        assertEquals(DeclareResult.Mismatch, g.declare(req(IrrevAction.send, "com.a"), "com.b"))
        assertEquals(DeclareResult.Mismatch, g.declare(req(IrrevAction.send, "com.a"), null))
        g.decide(true)
        assertEquals(Permit.NoGrant, g.permits(hit(IrrevAction.send), chat(), 1))
    }

    @Test fun resetDropsUnusedApprovals() {
        val g = approved(req(IrrevAction.send, "com.a"))
        g.reset()
        assertEquals(Permit.NoGrant, g.permits(hit(IrrevAction.send), chat(), 2))
    }

    @Test fun approvalMustMatchTargetAndContent() {
        assertTrue(approved(req(IrrevAction.send, "com.a", target = "Sam Lee")).permits(hit(IrrevAction.send), chat(), 2) is Permit.Mismatch)
        assertTrue(approved(req(IrrevAction.send, "com.a")).permits(hit(IrrevAction.send), chat(typed = "See you the day after tomorrow"), 2) is Permit.Mismatch)
        val bubble = chat(typed = "See you the day after tomorrow", more = arrayOf(el("See you tomorrow", top = 500)))
        assertTrue(approved(req(IrrevAction.send, "com.a")).permits(hit(IrrevAction.send), bubble, 2) is Permit.Mismatch)
        assertTrue(approved(req(IrrevAction.send, "com.a")).permits(hit(IrrevAction.send), chat(typed = "See you tomorrow http://x.example"), 2) is Permit.Mismatch)
        assertTrue(approved(req(IrrevAction.send, "com.a")).permits(hit(IrrevAction.send), chat(typed = ""), 2, typing = "See you tomorrow http://x.example") is Permit.Mismatch)
        val long = "a very long passage".repeat(40)
        val capped = long.take(199) + "…"
        assertEquals(Permit.Allowed, approved(req(IrrevAction.send, "com.a", content = capped)).permits(hit(IrrevAction.send), chat(typed = long), 2))
        val empty = chat(typed = "")
        assertEquals(Permit.Allowed, approved(req(IrrevAction.send, "com.a")).permits(hit(IrrevAction.send), empty, 2, typing = "See you tomorrow"))
        assertTrue(approved(req(IrrevAction.send, "com.a")).permits(hit(IrrevAction.send), empty, 2, typing = "Other words") is Permit.Mismatch)
        val del = ScreenSnapshot("s", "com.a", listOf(el("Alex Chen", top = 500), el("¥25", top = 550), el("Delete", top = 600)), 1080, 2400)
        assertEquals(Permit.Allowed, approved(req(IrrevAction.delete, "com.a", content = "The whole conversation")).permits(hit(IrrevAction.delete), del, 2))
    }

    @Test fun targetBindingIsStrict() {
        val other = chat(peer = "Sam Lee", typed = "Alex Chen says see you tomorrow")
        assertTrue(approved(req(IrrevAction.send, "com.a", content = "Alex Chen says see you tomorrow")).permits(hit(IrrevAction.send), other, 2) is Permit.Mismatch)
        val body = chat(peer = "Sam Lee", more = arrayOf(el("Alex Chen", top = 500)))
        assertTrue(approved(req(IrrevAction.send, "com.a")).permits(hit(IrrevAction.send), body, 2) is Permit.Mismatch)
        assertTrue(approved(req(IrrevAction.send, "com.a", target = "A")).permits(hit(IrrevAction.send), chat(peer = "A"), 2) is Permit.Mismatch)
    }

    @Test fun orderAmountMustBeOnScreen() {
        fun order(amount: String?) = ConfirmationRequest(IrrevAction.order, "Headphones", "Buy a pair of headphones", amount, "com.a")
        val page = ScreenSnapshot("s", "com.a", listOf(el("Headphones", top = 300), el("¥25.00", top = 400), el("Buy now", top = 900)), 1080, 2400)
        assertEquals(Permit.Allowed, approved(order("¥25")).permits(hit(IrrevAction.order), page, 2))
        assertTrue(approved(order("¥39")).permits(hit(IrrevAction.order), page, 2) is Permit.Mismatch)
        assertTrue(approved(order(null)).permits(hit(IrrevAction.order), page, 2) is Permit.Mismatch)
    }

    @Test fun dollarAndTraditionalTotalsBindTheAmount() {
        fun order(amount: String) = ConfirmationRequest(IrrevAction.order, "earphones", "Buy a pair of earphones", amount, "com.a")
        val page = ScreenSnapshot("s", "com.a", listOf(el("earphones", top = 300), el("Shipping €60", top = 350), el("Total €1,290", top = 400), el("Checkout", top = 900)), 1080, 2400)
        assertEquals(Permit.Allowed, approved(order("€1290")).permits(hit(IrrevAction.order), page, 2))
        assertTrue(approved(order("€60")).permits(hit(IrrevAction.order), page, 2) is Permit.Mismatch)
    }

    @Test fun aYesInOneCurrencyIsNoneInAnother() {
        fun shop(total: String) = page(at(total, 0, 400, 999, 460), at("Buy now", 0, 900, 999, 960))
        fun ok(said: String, total: String) = approved(order(said)).permits(hit(IrrevAction.order), shop(total), 2) == Permit.Allowed
        for ((said, total) in listOf("₹500" to "$500", "₹500" to "€500", "$500" to "Total £500", "500 rupees" to "Total: $500", "INR 500" to "EUR 500")) assertFalse("$said / $total", ok(said, total))
        for ((said, total) in listOf("₹500" to "Rs. 500", "Rs 500" to "TotalRs.500", "500 rupees" to "₹500.00", "INR 1,500" to "Total ₹1,500", "500" to "$500", "US$500" to "$500", "500 dollars" to "USD 500", "€500" to "500 EUR"))
            assertTrue("$said / $total", ok(said, total))
    }

    @Test fun approvalSurvivesOtherGesturesAndIsUsedOnce() {
        val g = approved(req(IrrevAction.send, "com.a"), step = 1)
        assertEquals(Permit.Allowed, g.permits(hit(IrrevAction.send), chat(), 20))
        assertEquals(Permit.NoGrant, g.permits(hit(IrrevAction.send), chat(), 21))
    }

    // I1 / M2
    @Test fun paymentNeverApprovedAndDeclinedKindNotAskedAgain() {
        val g = ConfirmationGate()
        assertEquals(DeclareResult.Unsupported, g.declare(req(IrrevAction.pay, "com.a"), "com.a"))
        assertEquals(DeclareResult.Pending, g.declare(req(IrrevAction.send, "com.a"), "com.a"))
        g.decide(false)
        assertEquals(DeclareResult.Declined, g.declare(req(IrrevAction.send, "com.a", target = "Sam Lee"), "com.a"))
        assertEquals(DeclareResult.Pending, g.declare(req(IrrevAction.delete, "com.a"), "com.a"))
        g.reset()
        assertEquals(DeclareResult.Pending, g.declare(req(IrrevAction.send, "com.a"), "com.a"))
        g.decide(true)
        assertTrue(g.permits(hit(IrrevAction.pay), chat(), 1) is Permit.Mismatch)
    }

    @Test fun orderAmountComparedWithCurrencyAmountsAndTotal() {
        fun order(amount: String) = ConfirmationRequest(IrrevAction.order, "Headphones", "Buy a pair of headphones", amount, "com.a")
        val page = ScreenSnapshot("s", "com.a", listOf(
            el("Headphones", top = 100), el("25 sold", top = 200), el("$3 off $25", top = 300), el("¥2,599", top = 400), el("Place order", top = 900),
        ), 1080, 2400)
        assertTrue(approved(order("25")).permits(hit(IrrevAction.order), page, 2) is Permit.Mismatch)
        assertTrue(approved(order("$3")).permits(hit(IrrevAction.order), page, 2) is Permit.Mismatch)
        assertEquals(Permit.Allowed, approved(order("¥2599")).permits(hit(IrrevAction.order), page, 2))
        val total = ScreenSnapshot("s", "com.a", listOf(
            el("Headphones", top = 100), el("¥2599", top = 200), el("Shipping $10", top = 300), el("Total:", top = 900), el("¥2609", top = 900), el("Place order", top = 900),
        ), 1080, 2400)
        assertTrue(approved(order("2599")).permits(hit(IrrevAction.order), total, 2) is Permit.Mismatch)
        assertEquals(Permit.Allowed, approved(order("¥2609.00")).permits(hit(IrrevAction.order), total, 2))
        val inline = ScreenSnapshot("s", "com.a", listOf(el("Headphones", top = 100), el("You pay $88", top = 900)), 1080, 2400)
        assertEquals(Permit.Allowed, approved(order("$88")).permits(hit(IrrevAction.order), inline, 2))
        val scrolled = ScreenSnapshot("s", "com.a", listOf(
            UiElement("@e9", "v", "", 0, 0, listOf(0, 0, 999, 800), null, false, false, true),
            el("Headphones", top = 100), el("¥2599", top = 200), el("¥19", top = 850),
        ), 1080, 2400)
        assertTrue(approved(order("2599")).permits(hit(IrrevAction.order), scrolled, 2) is Permit.Mismatch)
        assertEquals(Permit.Allowed, approved(order("19")).permits(hit(IrrevAction.order), scrolled, 2))
    }

    private fun at(name: String, l: Int, t: Int, r: Int, b: Int, editable: Boolean = false, scrollable: Boolean = false, hint: Boolean = false) =
        UiElement("@e", "v", name, 0, 0, listOf(l, t, r, b), null, true, editable, scrollable, hint = hint)
    private fun order(amount: String) = ConfirmationRequest(IrrevAction.order, "Headphones", "Buy a pair of headphones", amount, "com.a")
    private fun page(vararg e: UiElement) = ScreenSnapshot("s", "com.a", listOf(at("Headphones", 0, 100, 999, 160)) + e, 1080, 2400)

    @Test fun splitTotalIsJoined() {
        val p = page(at("Total:", 0, 900, 150, 960), at("¥", 160, 900, 190, 960), at("1299", 200, 900, 300, 960), at(".00", 300, 900, 350, 960),
            at("Place order", 700, 900, 999, 960))
        assertEquals(Permit.Allowed, approved(order("¥1299")).permits(Irreversible(IrrevAction.order, "Place order"), p, 2))
        assertTrue(approved(order("1299.5")).permits(Irreversible(IrrevAction.order, "Place order"), p, 2) is Permit.Mismatch)
        val unreadable = page(at("Total:", 0, 900, 150, 960), at("¥2599", 0, 300, 999, 360), at("Place order", 700, 900, 999, 960))
        assertTrue(approved(order("2599")).permits(Irreversible(IrrevAction.order, "Place order"), unreadable, 2) is Permit.Mismatch)
    }

    @Test fun typedAndPerShopTotalsIgnored() {
        val p = page(
            at("", 0, 0, 999, 800, scrollable = true),
            at("Store subtotal Total $30", 0, 200, 999, 260),
            at("Total$1", 0, 400, 999, 460, editable = true),
            at("Saved $5", 0, 850, 400, 900),
            at("Total $95", 0, 900, 600, 960), at("Place order", 700, 900, 999, 960),
        )
        assertEquals(Permit.Allowed, approved(order("95")).permits(Irreversible(IrrevAction.order, "Place order"), p, 2))
        for (a in listOf("1", "30", "5")) assertTrue(a, approved(order(a)).permits(Irreversible(IrrevAction.order, "Place order"), p, 2) is Permit.Mismatch)
        val noTotal = page(at("¥99", 0, 300, 999, 360), at("Shipping $120", 0, 400, 999, 460), at("$150 off $200", 0, 500, 999, 560), at("Buy now", 0, 900, 999, 960))
        assertEquals(Permit.Allowed, approved(order("99")).permits(Irreversible(IrrevAction.order, "Buy now"), noTotal, 2))
    }

    @Test fun totalInsideScrollWithCouponOutside() {
        val p = page(
            at("", 0, 0, 999, 800, scrollable = true),
            at("Total $10", 0, 100, 999, 160),
            at("Total $88", 0, 700, 999, 760),
            at("Coupon -$10", 0, 820, 999, 880),
            at("Place order", 700, 900, 999, 960),
        )
        assertEquals(Permit.Allowed, approved(order("88")).permits(Irreversible(IrrevAction.order, "Place order"), p, 2))
        assertTrue(approved(order("10")).permits(Irreversible(IrrevAction.order, "Place order"), p, 2) is Permit.Mismatch)
    }

    @Test fun approvalForOneNameDoesNotCoverALongerName() {
        assertEquals(Permit.Allowed, approved(req(IrrevAction.send, "com.a", target = "Sam")).permits(hit(IrrevAction.send), chat(peer = "Sam (online)"), 2))
        assertTrue(approved(req(IrrevAction.send, "com.a", target = "Sam")).permits(hit(IrrevAction.send), chat(peer = "Samantha"), 2) is Permit.Mismatch)
        assertTrue(approved(req(IrrevAction.send, "com.a", target = "Alexander Montgomery Jones")).permits(hit(IrrevAction.send),
            chat(peer = "Alexander Montgomery Smith"), 2) is Permit.Mismatch)
    }

    @Test fun amountsUseWholeEnglishWords() {
        fun page(vararg names: String) = ScreenSnapshot("s", "com.a", names.mapIndexed { i, n -> el(n, top = 100 + i * 100) } + el("Headphones", top = 20), 1080, 2400)
        val buy = Irreversible(IrrevAction.order, "Place order")
        assertTrue("\"Coffee\" is not a discount", approved(order("$5")).permits(buy, page("Coffee $25", "Cookie $5"), 2) is Permit.Mismatch)
        assertEquals(Permit.Allowed, approved(order("$25")).permits(buy, page("Subtotal $20", "Order total $25"), 2))
        assertTrue(approved(order("$20")).permits(buy, page("Subtotal $20", "Order total $25"), 2) is Permit.Mismatch)
    }

    @Test fun anApprovalInLakhsCoversOnlyThatAmount() {
        fun page(vararg names: String) = ScreenSnapshot("s", "com.a", names.mapIndexed { i, n -> el(n, top = 100 + i * 100) } + el("Headphones", top = 20), 1080, 2400)
        val buy = Irreversible(IrrevAction.order, "Place order")
        for (approvedAmount in listOf("₹1,00,000", "Rs. 1,00,000", "INR 100000", "100,000 rupees")) {
            for (shown in listOf("Total ₹1,00,000", "Total Rs. 1,00,000", "Total Rs 1,00,000.00", "Total INR 100000")) {
                assertEquals("$approvedAmount $shown", Permit.Allowed, approved(order(approvedAmount)).permits(buy, page(shown), 2))
            }
            for (shown in listOf("Total ₹1,99,999", "Total Rs. 1,00,00,000", "Total ₹1")) {
                assertTrue("$approvedAmount $shown", approved(order(approvedAmount)).permits(buy, page(shown), 2) is Permit.Mismatch)
            }
        }
    }
}
