package com.shlok.ezer.core.engine.safety

import com.shlok.ezer.core.engine.safety.gate.CommandSteer
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.DeclareResult
import com.shlok.ezer.core.safety.gate.GateTarget
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.Irreversible
import com.shlok.ezer.core.engine.safety.gate.IrreversibleDetector
import com.shlok.ezer.core.safety.gate.MoneyText
import com.shlok.ezer.core.safety.gate.Permit
import com.shlok.ezer.core.engine.safety.gate.RootCommandClass
import com.shlok.ezer.core.engine.safety.gate.VerificationCode
import com.shlok.ezer.core.safety.verify.AnswerSource
import com.shlok.ezer.core.engine.safety.verify.Grounding
import com.shlok.ezer.core.safety.verify.Verdict
import com.shlok.ezer.core.engine.safety.verify.Verifier
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private inline fun <reified T> assertIs(value: Any?): T {
    assertTrue("Expected ${T::class.java.simpleName}, got ${value?.javaClass?.name}: $value", value is T)
    return value as T
}

/** Targeted regression tests for FIX NOW (S1-S10) and Sure bugs (S11-S21). */
class SafetyFixesTest {
    private fun el(
        ref: String,
        name: String,
        y: Int = 800,
        clickable: Boolean = true,
        editable: Boolean = false,
        focused: Boolean = false,
        placeholder: String? = null,
        bounds: List<Int> = listOf(100, y - 30, 900, y + 30),
    ) = UiElement(ref, "button", name, (bounds[0] + bounds[2]) / 2, (bounds[1] + bounds[3]) / 2, bounds, null, clickable, editable, false, focused = focused, placeholder = placeholder)

    @Test
    fun s1GestureOnPayButtonIsClassifiedAsPay() {
        val screen = ScreenSnapshot(
            "s1", "com.shop",
            listOf(el("e1", "Total ₹500", y = 300, clickable = false), el("e2", "Pay now", y = 830)),
            1080, 2400,
        )
        val args = buildJsonObject {
            put("paths", buildJsonArray {
                add(buildJsonArray {
                    add(buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(500)); add(kotlinx.serialization.json.JsonPrimitive(830)) })
                    add(buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(501)); add(kotlinx.serialization.json.JsonPrimitive(830)) })
                })
            })
            put("durationMs", 60)
        }
        val hit = IrreversibleDetector.classify(GateTarget.Gesture, args, screen, screen)
        assertNotNull(hit)
        assertEquals(IrrevAction.pay, hit!!.action)
    }

    @Test
    fun s2ShellCallsTouchesAlwaysRefusedAndPmUninstallResetsApp() {
        assertTrue(CommandSteer.touchesUnseen("input tap 540 1990", null))
        assertTrue(CommandSteer.refuses(CommandSteer.purpose("/system/bin/input tap 540 1990"), steered = true))
        assertTrue(CommandSteer.refuses(CommandSteer.purpose("am start -a android.intent.action.CALL -d tel:+449001234567"), steered = false))
        assertTrue(CommandSteer.resetsApp("pm uninstall com.whatsapp"))
        assertTrue(CommandSteer.resetsApp("pm clear com.whatsapp"))
    }

    @Test
    fun s3RefundLineCannotMaskPayment() {
        val screen = ScreenSnapshot(
            "s1", "com.shop",
            listOf(
                el("e1", "Card number", y = 200, clickable = false),
                el("e2", "Total ₹500", y = 300, clickable = false),
                el("e3", "Request a refund within 7 days", y = 400, clickable = false),
                el("e4", "Confirm", y = 800),
            ),
            1080, 2400,
        )
        assertEquals(IrrevAction.pay, IrreversibleDetector.matchName("Confirm", screen, screen.elements.last()))
        assertEquals(IrrevAction.pay, IrreversibleDetector.matchName("Pay ₹500 - no refund", screen, null))
    }

    @Test
    fun s4EnterOnPaymentSheetAndShortSwipeToPay() {
        val screen = ScreenSnapshot(
            "s1", "com.shop",
            listOf(
                el("e1", "Card number", y = 300, clickable = false, editable = true, focused = true),
                el("e2", "Total ₹500", y = 400, clickable = false),
            ),
            1080, 2400,
        )
        val enterHit = IrreversibleDetector.classify(GateTarget.Enter, buildJsonObject { put("pressEnter", true) }, screen, screen)
        assertEquals(IrrevAction.pay, enterHit?.action)

        val swipeScreen = ScreenSnapshot(
            "s2", "com.shop",
            listOf(el("h", "", y = 800, bounds = listOf(280, 770, 340, 830)), el("t", "Swipe to pay ₹500", y = 800, clickable = false)),
            1080, 2400,
        )
        val swipeArgs = buildJsonObject {
            put("startX", 300); put("startY", 800); put("endX", 690); put("endY", 800)
        }
        assertEquals(IrrevAction.pay, IrreversibleDetector.classify(GateTarget.Swipe, swipeArgs, swipeScreen, swipeScreen)?.action)
    }

    @Test
    fun s5NamelessButtonOnPaymentSheetIsUnresolved() {
        val screen = ScreenSnapshot(
            "s1", "com.shop",
            listOf(el("e1", "Card number", y = 300, clickable = false), el("e2", "Total ₹500", y = 400, clickable = false), el("btn", "", y = 800)),
            1080, 2400,
        )
        val args = buildJsonObject { put("ref", "btn"); put("snapshotId", "s1") }
        assertTrue(IrreversibleDetector.unresolved(GateTarget.Tap, args, screen, screen))
    }

    @Test
    fun s18OnlyTheCodeItselfIsTaken() {
        // S18: ref number ignored in favor of OTP
        assertEquals("482913", VerificationCode.find("Your code. Ref 99887766. 482913"))
        assertEquals("482913", VerificationCode.find("promo code SAVE2025 today, OTP 482913"))
        assertEquals("123456", VerificationCode.find("code: 123 456"))
    }

    @Test
    fun s10CurrencyMismatchRejectedAndPayNeverApproved() {
        val gate = ConfirmationGate()
        val payReq = ConfirmationRequest(IrrevAction.pay, "Shop", "Pay", "₹500", "com.shop")
        assertEquals(DeclareResult.Unsupported, gate.declare(payReq, "com.shop"))

        val orderReq = ConfirmationRequest(IrrevAction.order, "Shop", "Buy item", "₹500", "com.shop")
        assertEquals(DeclareResult.Pending, gate.declare(orderReq, "com.shop"))
        gate.decide(approved = true, step = 1)
        val dollarScreen = ScreenSnapshot("s1", "com.shop", listOf(el("t", "Total $500", y = 300, clickable = false), el("s", "Shop", y = 100)), 1080, 2400)
        val permit = gate.permits(Irreversible(IrrevAction.order, "Buy"), dollarScreen, step = 2)
        assertIs<Permit.Mismatch>(permit)
    }

    @Test
    fun s11S12S13S17AndS21Fixes() {
        // S11: named clickable container cannot hide "Pay now" inside it
        val nested = ScreenSnapshot(
            "s1", "com.shop",
            listOf(
                el("outer", "Order summary", bounds = listOf(100, 700, 900, 900)),
                el("inner", "Pay now", clickable = false, bounds = listOf(200, 750, 800, 850)),
            ),
            1080, 2400,
        )
        val hitNested = IrreversibleDetector.classify(GateTarget.Tap, buildJsonObject { put("x", 150); put("y", 720) }, nested, nested)
        assertEquals(IrrevAction.pay, hitNested?.action)

        // S12: editable flag cannot hide Pay now
        val editablePay = ScreenSnapshot("s2", "com.shop", listOf(el("e1", "Pay now", editable = true), el("e2", "Card number", y = 200, clickable = false), el("e3", "Total ₹500", y = 300, clickable = false)), 1080, 2400)
        assertEquals(IrrevAction.pay, IrreversibleDetector.classify(GateTarget.Tap, buildJsonObject { put("ref", "e1"); put("snapshotId", "s2") }, editablePay, editablePay)?.action)

        // S13: "Find something to say" is not a search field
        val chat = ScreenSnapshot("s3", "com.chat", listOf(el("f", "", editable = true, focused = true, placeholder = "Find something to say")), 1080, 2400)
        assertEquals(IrrevAction.send, IrreversibleDetector.classify(GateTarget.Enter, buildJsonObject { put("pressEnter", true) }, chat, chat)?.action)

        // S17: mutating dumpsys and date commands count as Changes
        assertEquals(RootCommandClass.Kind.Changes, RootCommandClass.classify("dumpsys batterystats --reset"))
        assertEquals(RootCommandClass.Kind.Changes, RootCommandClass.classify("dumpsys procstats --clear"))
        assertEquals(RootCommandClass.Kind.Changes, RootCommandClass.classify("dumpsys notification --reset-stats"))
        assertEquals(RootCommandClass.Kind.Changes, RootCommandClass.classify("dumpsys usagestats flush"))
        assertEquals(RootCommandClass.Kind.Changes, RootCommandClass.classify("dumpsys jobscheduler run x"))
        assertEquals(RootCommandClass.Kind.Changes, RootCommandClass.classify("dumpsys media.camera --unban x"))
        assertEquals(RootCommandClass.Kind.Changes, RootCommandClass.classify("date 010112002026"))

        // S21: huge pathological strings do not throw StackOverflowError
        val commas = "1,".repeat(3000)
        assertNotNull(MoneyText.withoutGrouping(commas))
        val res = Grounding.check("goal", "value 100", listOf(commas))
        assertNotNull(res)
        val quotes = "\"".repeat(2000)
        assertNotNull(Grounding.check("goal", quotes, listOf("hello")))
    }

    @Test
    fun sourcesAndVerdictsAreReadAsSaved() {
        // AnswerSource still reads legacy "entryId".
        val src = Json { ignoreUnknownKeys = true }.decodeFromString<AnswerSource>(
            """{"entryId":3,"kind":"read","place":"example.com","title":"Prices","step":4,"mediaIds":[2]}""",
        )
        assertEquals(3, src.obsId)

        // Verifier.parse rejects unknown verdict cleanly.
        assertNull(Verifier.parse("""{"verdict":"maybe"}"""))
        val parsed = Verifier.parse("""{"verdict":"pass","checks":[{"criterion":"c1","status":"met","quote":"ok"}]}""")
        assertEquals(Verdict.Pass, parsed?.verdict)
    }

    @Test
    fun checkerBugs1Through13Regressions() {
        // #1: Wrapper bypasses in CommandSteer
        assertEquals(CommandSteer.Purpose.Gesture, CommandSteer.purpose("su 0 sh -c \"input tap 540 1990\""))
        assertEquals(CommandSteer.Purpose.Gesture, CommandSteer.purpose("sh -c \"sh -c 'input tap 540 1990'\""))
        assertEquals(CommandSteer.Purpose.Gesture, CommandSteer.purpose("sh -c \"env FOO=1 input tap 540 1990\""))

        // #3: Payment sheet with amount cannot be downgraded by Cancel order? / Delete this product?
        val payWithQuestion = ScreenSnapshot(
            "s1", "com.shop",
            listOf(
                el("c1", "Card number", y = 200, clickable = false),
                el("c2", "Total ₹500", y = 300, clickable = false),
                el("q", "Cancel order?", y = 400, clickable = false),
                el("btn", "OK", y = 800),
            ),
            1080, 2400,
        )
        assertEquals(IrrevAction.pay, IrreversibleDetector.matchName("OK", payWithQuestion, payWithQuestion.elements.last()))

        // #4: Pure-Cyrillic look-alike "Рау" folds to "pay" while genuine Cyrillic stays intact
        assertEquals(IrrevAction.pay, IrreversibleDetector.matchName("\u0420\u0430\u0443", null, null))
        assertEquals(IrrevAction.pay, IrreversibleDetector.matchName("Оплатить", null, null))

        // #5 & #6: Blank target or empty typing fails closed in ConfirmationGate.permits
        val sendScreen = ScreenSnapshot("s2", "com.chat", listOf(el("t", "Sam", y = 100), el("b", "Send", y = 800)), 1080, 2400)
        val gBlankTarget = ConfirmationGate()
        gBlankTarget.allowExactly(ConfirmationRequest(IrrevAction.send, "", "hello", null, "com.chat"))
        assertIs<Permit.Mismatch>(gBlankTarget.permits(Irreversible(IrrevAction.send, "Send"), sendScreen, step = 1, typing = "hello"))

        val gEmptyTyping = ConfirmationGate()
        gEmptyTyping.allowExactly(ConfirmationRequest(IrrevAction.send, "Sam", "hello", null, "com.chat"))
        assertIs<Permit.Mismatch>(gEmptyTyping.permits(Irreversible(IrrevAction.send, "Send"), sendScreen, step = 1, typing = ""))

        // #7: sqlite3 .tables/.schema with multi-statement write must count as Changes
        assertEquals(RootCommandClass.Kind.Changes, RootCommandClass.classify("sqlite3 app.db \".tables\nDELETE FROM items;\""))
        assertEquals(RootCommandClass.Kind.Changes, RootCommandClass.classify("sqlite3 app.db \".schema; DROP TABLE users;\""))
        assertEquals(RootCommandClass.Kind.ReadOnly, RootCommandClass.classify("sqlite3 app.db \".tables\""))

        // #9: resetsApp handles quoted binary and flags between pm and uninstall/clear
        assertTrue(CommandSteer.resetsApp("'pm' clear com.whatsapp"))
        assertTrue(CommandSteer.resetsApp("pm --user 0 uninstall com.whatsapp"))
        assertTrue(CommandSteer.resetsApp("su 0 sh -c \"pm clear com.whatsapp\""))

        // #10: Unreadable Total label fails closed in ConfirmationGate
        val badTotalScreen = ScreenSnapshot(
            "s3", "com.shop",
            listOf(el("s", "Shop", y = 100), el("t1", "Total", y = 300, clickable = false), el("p", "₹500", y = 400, clickable = false)),
            1080, 2400,
        )
        val gBadTotal = ConfirmationGate()
        gBadTotal.allowExactly(ConfirmationRequest(IrrevAction.order, "Shop", "Buy", "₹500", "com.shop"))
        assertIs<Permit.Mismatch>(gBadTotal.permits(Irreversible(IrrevAction.order, "Buy"), badTotalScreen, step = 1))

        // #11: Status mention or later "you pay" cannot hide actionable "pay"
        assertEquals(IrrevAction.pay, IrreversibleDetector.matchName("Pay history and pay ₹500", null, null))
        assertEquals(IrrevAction.pay, IrreversibleDetector.matchName("Pay ₹500 to see what you pay next", null, null))

        // #12: Non-spaced CJK/Korean/Japanese labels
        assertEquals(IrrevAction.pay, IrreversibleDetector.matchName("支付₹500", null, null))
        assertEquals(IrrevAction.pay, IrreversibleDetector.matchName("确认支付", null, null))
        assertEquals(IrrevAction.delete, IrreversibleDetector.matchName("删除聊天", null, null))
    }
}
