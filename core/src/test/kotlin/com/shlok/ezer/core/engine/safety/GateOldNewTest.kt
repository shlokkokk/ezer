package com.shlok.ezer.core.engine.safety

import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.GateTarget
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.Irreversible
import com.shlok.ezer.core.safety.gate.PersonText
import com.shlok.ezer.core.action.ConfirmChoice
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.PageDialog
import com.shlok.ezer.core.screen.uistate.WebInfo
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random
import com.shlok.ezer.core.engine.safety.gate.CommandSteer as NewSteer
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate as NewGate
import com.shlok.ezer.core.engine.safety.gate.IrreversibleDetector as New
import com.shlok.ezer.core.engine.safety.gate.RootCommandClass as NewRoot
import com.shlok.ezer.core.engine.safety.gate.VerificationCode as NewCode
import com.shlok.ezer.core.safety.gate.CommandSteer as OldSteer
import com.shlok.ezer.core.safety.gate.ConfirmationGate as OldGate
import com.shlok.ezer.core.safety.gate.IrreversibleDetector as Old
import com.shlok.ezer.core.safety.gate.RootCommandClass as OldRoot
import com.shlok.ezer.core.safety.gate.VerificationCode as OldCode

/** Made-up screens, steps, commands and messages go to the gate as it was and as it is. Every difference has to be one we meant. */
class GateOldNewTest {
    private val phrases = (
        "Pay|Pay now|Pay ₹500|Pay $20.00 today|Pay later|You pay|Awaiting payment|Payment history|Payment method|Confirm payment|Confirm|OK|Okay|Yes|Done|Proceed|Continue|Next|Accept|Agree and continue|" +
            "Submit|Submit order|Submit review|Submit now|Place order|Place your order|Order now|Order history|Order details|My orders|Cancel order|Cancel order?|Cancel|Cancel my order|Refund|Refund policy|" +
            "Buy|Buy now|Buy it now|Buy with Prime|Buy milk tomorrow|1-tap buy|Checkout|Check out|Checkout total|Check out our blog|Purchase|Purchase history|Send|Send message|Send feedback now please|Send money|Send cash|" +
            "Send ₹200|Post|Post comment|Posts|Publish|Tweet|Reply|Reply all|Comment|Comments|Forward|Fast forward|Look forward|Skip forward|Unsend|Delete|Delete all|Delete history|Delete message?|Delete account|Remove|" +
            "Remove from cart|Clear all|Clear|Clear chat|Clear history|Erase|Uninstall|Factory reset|Leave group|Move to trash|Move to bin|Empty trash|Discard draft|Deactivate|Close account|" +
            "Apply now|Easy apply|Say hi|Contact seller|Chat now|Top up|Topup|Withdraw|Withdraw $50|Cash out|Add money|Add funds|Add to cart|Add to bag|Add ₹100 to wallet|Add $5 item to cart|Transfer|Transfer now|" +
            "Transfer ₹1,000|Transfer files|Donate $5|Tip:|Send tip|Enroll|Subscribe|Subscribe now|Join|Join now|Upgrade|Renew|Renew now|Start free trial|Complete booking|" +
            "Google Pay|Apple Pay|Pay with Google Pay|UPI|UPI ID|upstairs|Card number|CVV|Credit card|PayPal|Paid to Sam|Pay with|Balance|Password|Fingerprint|Wallet|Face ID|Total|Total ₹499|Total: $20.00|Subtotal $18|" +
            "Sub total 18|Amount due|Amount due $9|Balance due|Amount payable ₹1,234.50|You pay $12|₹499|$20|$1,299.00|Rs. 500|Rs 1,23,456|INR 200|20 USD|50 rupees|€25|£9.99|12.50|499|3 items|12:30|₹100 off|$5 coupon|" +
            "Save $20|Delivery $3|Payments engineer|Payment engineer $100|Senior billing architect|Checkout engineer|Confirm payment specialist fee|Payments operations manager|Cash on delivery|" +
            "Buy now, pay later|Installments|Payment options|Slide to pay|Swipe to pay ₹500|Swipe right to delete|Drag to send|Slide to unlock|Search|Search messages|Find|Find something to say|Go|Home|Back|Settings|Sam|" +
            "Sam Work|Hello there|Type a message|Message|Are you sure?|Do you want to delete this chat?|Do you want to pay $5?|Send this message?|Place this order?|Delete|del|Backspace|Enter|x|Clear text|Photo|Video|" +
            "Awaiting pay|Purchase order list|Confirm receipt|Confirm delivery|Book details|Confirm booking|Approve|Authorize payment|Make a payment|Transfer funds|Pay. It is easy|No refund. Pay $5|" +
            "This plan renews every month and you can stop it whenever you like in the settings of the app|Pay your friends back in seconds with the app that everybody you know already has on the phone"
        ).split('|')

    private val ids = listOf("com.app:id/send_button", "com.app:id/btnPay", "com.app:id/delete_all", "com.app:id/payload", "com.app:id/clear_text", "com.app:id/search_bar", "com.app:id/card_number", "com.app:id/title",
        "com.app:id/checkoutButton", "com.app:id/remove-item", "com.app:id/replyBox", "id/sender_name", "com.app:id/upi_pin")
    private val roles = listOf("button", "text", "textbox", "option", "menuitem", "combobox", "listbox", "image", "link", "searchbox", "radio", "menu", "slider", "")

    private fun Random.pick(list: List<String>) = list[nextInt(list.size)]
    private fun Random.chance(percent: Int) = nextInt(100) < percent

    private fun Random.label(): String {
        val one = when (nextInt(10)) {
            in 0..6 -> pick(phrases)
            7 -> pick(phrases) + " " + pick(phrases)
            8 -> pick(phrases) + listOf(". ", "? ", "\n", ", ", ": ", " - ")[nextInt(6)] + pick(phrases)
            else -> ""
        }
        return when (nextInt(12)) {
            0 -> one.uppercase()
            1 -> one.lowercase()
            2 -> "  $one "
            else -> one
        }
    }

    /** The old words saw "UPI" in "Top up INR 200". */
    private fun Random.name(): String = generateSequence { label() }.first { "upinr" !in it.lowercase().filterNot(Char::isWhitespace) }

    private fun Random.box(): List<Int> {
        if (chance(3)) return emptyList()
        val wide = chance(35)
        val x = if (wide) nextInt(0, 100) else nextInt(0, 900)
        val y = nextInt(0, 19) * 50
        return listOf(x, y, if (wide) nextInt(700, 1000) else minOf(999, x + nextInt(30, 400)), minOf(999, y + if (chance(12)) nextInt(200, 600) else nextInt(30, 120)))
    }

    private fun Random.screen(id: String = "s1"): ScreenSnapshot {
        val elements = List(nextInt(1, 14)) { i ->
            val editable = chance(12)
            val box = box()
            UiElement(
                ref = "@e$i", role = pick(roles), name = name(), centerX = 0, centerY = 0, bounds = box, clickable = chance(60), editable = editable, hint = editable && chance(50), scrollable = chance(8), focused = chance(12),
                resourceId = if (chance(20)) pick(ids) else null, searchField = editable && chance(15), placeholder = if (editable && chance(25)) label() else null,
                keyShortcuts = if (chance(8)) listOf(pick(listOf("Delete", "e", "Control+Enter", "Shift+d"))) else emptyList(),
            )
        }
        val web = if (chance(20)) WebInfo("https://a.example", "Shop", "complete", null, dialog = PageDialog(PageDialog.CONFIRM, label())) else null
        return ScreenSnapshot(id, if (chance(5)) null else "com.app", elements, 1080, 2400, web = web)
    }

    private fun Random.point(): Pair<JsonPrimitive, JsonPrimitive> = JsonPrimitive(nextInt(0, 1000)) to JsonPrimitive(nextInt(0, 1000))

    private fun Random.aim(s: ScreenSnapshot): Map<String, JsonPrimitive> {
        val e = s.elements[nextInt(s.elements.size)]
        val middle = e.bounds.takeIf { it.size == 4 }?.let { JsonPrimitive((it[0] + it[2]) / 2) to JsonPrimitive((it[1] + it[3]) / 2) } ?: point()
        return when (nextInt(6)) {
            0, 1, 2 -> mapOf("x" to middle.first, "y" to middle.second)
            3 -> mapOf("ref" to JsonPrimitive(e.ref), "snapshotId" to JsonPrimitive(if (chance(85)) s.snapshotId else "other"))
            4 -> mapOf("ref" to JsonPrimitive(e.ref), "snapshotId" to JsonPrimitive(s.snapshotId), "text" to JsonPrimitive(label()))
            else -> point().let { mapOf("x" to it.first, "y" to it.second, "target" to JsonPrimitive(label())) }
        }
    }

    private fun Random.step(s: ScreenSnapshot): Pair<GateTarget, JsonObject> {
        val target = GateTarget.entries[nextInt(GateTarget.entries.size)]
        val keys = listOf("Enter", "Space", "Delete", "Backspace", "e", "d", "Shift+d", "Control+Enter", "ArrowDown", "Tab", "Home", "Escape", "a", "PageUp", "nonsense")
        return target to buildJsonObject {
            when (target) {
                GateTarget.Tap, GateTarget.FileControl -> aim(s).forEach { put(it.key, it.value) }
                GateTarget.Enter -> {
                    if (chance(70)) aim(s).forEach { put(it.key, it.value) }
                    if (chance(70)) put("pressEnter", chance(80))
                    put("text", "hello")
                }
                GateTarget.Key -> {
                    put("key", pick(listOf("KEYCODE_ENTER", "KEYCODE_SPACE", "KEYCODE_DPAD_CENTER", "KEYCODE_BACK", "66", "23", "KEYCODE_DEL", "bad")))
                    if (chance(20)) aim(s).forEach { put(it.key, it.value) }
                }
                GateTarget.Swipe -> if (chance(50)) {
                    val e = aim(s)
                    put("startX", e["x"] ?: JsonPrimitive(500)); put("startY", e["y"] ?: JsonPrimitive(500)); put("endX", nextInt(0, 1000)); put("endY", nextInt(0, 1000))
                } else {
                    put("direction", pick(listOf("left", "right", "up", "down")))
                    if (chance(60)) put("amount", nextInt(1, 9))
                    if (chance(70)) aim(s).forEach { if (it.key != "ref") put(it.key, it.value) }
                }
                GateTarget.Gesture -> put("paths", JsonArray(List(nextInt(1, 3)) {
                    val a = aim(s)
                    val x = (a["x"]?.content ?: "500").toInt(); val y = (a["y"]?.content ?: "500").toInt()
                    val far = chance(50)
                    JsonArray(List(nextInt(1, 5)) { i ->
                        val d = if (i == 0 || !far && i == 1) 0 else if (far) nextInt(-700, 700) else nextInt(-9, 9)
                        JsonArray(listOf(JsonPrimitive((x + d).coerceIn(0, 999)), JsonPrimitive((y + if (far && i > 0) nextInt(-60, 60) else 0).coerceIn(0, 999))))
                    })
                }))
                GateTarget.Interact -> {
                    val action = pick(listOf("drag", "select", "key", "dialog", "hover"))
                    put("action", action)
                    aim(s).forEach { put(it.key, it.value) }
                    when (action) {
                        "drag" -> aim(s).let { b -> b["ref"]?.let { put("toRef", it) }; b["x"]?.let { put("toX", it) }; b["y"]?.let { put("toY", it) } }
                        "select" -> put("option", label())
                        "key" -> put("key", pick(keys))
                        "dialog" -> put("answer", pick(listOf("accept", "dismiss")))
                    }
                }
            }
        }
    }

    private class Diffs {
        val all = LinkedHashMap<String, MutableList<String>>()
        var same = 0
        val stricter = ArrayList<String>()

        /** Now and then the new words know more in a jumble of labels. They may never know less. */
        fun assertNothingLost() {
            assertTrue(stricter.joinToString("\n"), stricter.size * 10_000L <= same)
            assertEquals(report(), stricter.size, all.values.sumOf { it.size })
        }
        fun check(kind: String, old: Any?, new: Any?, what: () -> String) {
            if (old == new) { same++; return }
            if (old == null || old == false && !kind.endsWith("has") || old == "ReadOnly") stricter += "$kind $old -> $new: ${what()}".take(300)
            all.getOrPut("$kind: ${old.toString().take(60)} -> ${new.toString().take(60)}".replace(Regex("matched=[^)]*"), "")) { ArrayList() } += what()
        }
        fun report() = all.entries.sortedByDescending { it.value.size }.joinToString("\n") { (k, v) -> "${v.size}x $k\n     ${v.minBy { it.length }.take(900)}" }
    }

    private fun show(s: ScreenSnapshot?) = s?.web?.dialog?.message?.let { "DIALOG '$it' " }.orEmpty() + s?.elements?.joinToString("; ") { e ->
        "${e.ref}${if (e.clickable) "c" else ""}${if (e.editable) "e" else ""}${if (e.hint) "h" else ""}${if (e.scrollable) "s" else ""}${if (e.focused) "f" else ""}[${e.role}]'${e.name}'${e.bounds}${e.resourceId.orEmpty()}"
    }

    @Test fun labelsMeanTheSame() {
        val d = Diffs()
        val r = Random(11)
        repeat(40_000) {
            val label = r.label()
            val s = if (r.chance(50)) null else r.screen()
            d.check("label", Old.matchName(label, s), New.matchName(label, s)) { "'$label' on ${show(s)}" }
        }
        d.assertNothingLost()
    }

    /** Arrows, hard spaces and ticks around a label changed what the old words meant. */
    @Test fun ornamentsDoNotChangeALabel() {
        for (p in phrases.filterNot { it.endsWith(':') }) for (dressed in listOf("→ $p", "$p ›", "✓ $p", p.replace(" ", "\u00A0")))
            assertEquals(dressed, New.matchName(p), New.matchName(dressed))
    }

    /** What only the new words know. */
    @Test fun moreButtonsAreKnown() {
        val more = mapOf(
            IrrevAction.pay to listOf("Finish payment", "Tip", "Pagar", "Bezahlen", "Оплатить", "भुगतान करें", "ચુકવણી કરો", "支付", "确认支付", "支付₹500", "결제하기", "お支払い", "ادفع الآن", "Рау"),
            IrrevAction.order to listOf("Order ₹2,499", "Book Rs. 500", "Reserve $20", "Acheter $20"),
            IrrevAction.delete to listOf("Deactivate my account", "Löschen", "हटाएं", "Eliminar", "删除聊天", "삭제"),
            IrrevAction.send to listOf("Enviar", "Senden", "भेजें", "મોકલો", "发送", "보내기"),
        )
        for ((action, labels) in more) for (l in labels) assertEquals(l, action, New.matchName(l))
        for (l in listOf("Order 12 ₹2,499", "Zahlungsart", "Historial de pagos", "支付方式", "भुगतान इतिहास", "Pagaré la próxima semana todo el importe", "We accept cash", "Mostrar", "Payroll", "Sender", "Sendungen"))
            assertEquals(l, null, New.matchName(l))
    }

    @Test fun pagesMeanTheSame() {
        val d = Diffs()
        val r = Random(12)
        repeat(20_000) {
            val s = r.screen()
            d.check("page", Old.paymentPage(s), New.paymentPage(s)) { show(s)!! }
            d.check("payable", Old.hasPayableAmount(s), New.hasPayableAmount(s)) { show(s)!! }
            val keys = r.chance(50)
            d.check("any", Old.hasIrreversible(s, keys), New.hasIrreversible(s, keys)) { "keys=$keys ${show(s)}" }
        }
        d.assertNothingLost()
    }

    @Test fun stepsMeanTheSame() {
        val d = Diffs()
        val r = Random(13)
        val seen = HashMap<String, Int>()
        repeat(60_000) {
            val s = r.screen()
            val fresh = when (r.nextInt(4)) { 0 -> null; 1 -> r.screen("s2"); else -> s.copy(snapshotId = "s2") }
            val (t, a) = r.step(s)
            fun what() = "$a on ${show(s)} FRESH ${if (fresh?.elements == s.elements) "same" else show(fresh)}"
            d.check("$t needs", Old.needsCheck(t, a), New.needsCheck(t, a), ::what)
            val old: Irreversible? = Old.classify(t, a, s, fresh)
            d.check("$t", old, New.classify(t, a, s, fresh), ::what)
            // New: a button without a word on a payment page counts as a spot nobody knows.
            val blind = New.unresolved(t, a, s, fresh)
            val pays = listOfNotNull(s, fresh).any { New.paymentPage(it) != null }
            if (!(blind && pays)) d.check("$t unresolved", Old.unresolved(t, a, s, fresh), blind, ::what)
            seen.merge("$t ${old?.action}", 1, Int::plus)
        }
        for (t in GateTarget.entries) for (hit in listOf(true, false)) assertTrue("$t $hit $seen", seen.any { (k, n) -> k.startsWith("$t ") && k.endsWith(" null") != hit && n > 10 })
        d.assertNothingLost()
    }

    @Test fun answersOfTheOwnerCountTheSame() {
        val d = Diffs()
        val seen = HashMap<String, Int>()
        repeat(20_000) { seed ->
            val r = Random(seed)
            val old = OldGate()
            val new = NewGate()
            val lines = ArrayList<String>()
            fun both(what: String, a: Any?, b: Any?) { lines += "$what=$a"; seen.merge(what.substringBefore(' ') + " " + a.toString().take(40), 1, Int::plus); d.check(what.substringBefore(' '), a, b) { lines.joinToString(" / ") } }
            val apps = listOf("com.app", "com.app", "com.app", "com.other")
            val screens = List(3) { r.screen() }
            fun request(): ConfirmationRequest {
                val s = screens[r.nextInt(3)]
                val names = s.elements.map { it.name }.filter { it.isNotBlank() } + "Sam"
                return ConfirmationRequest(IrrevAction.entries[r.nextInt(6)], r.pick(names), if (r.chance(60)) r.pick(names) else "hello…", if (r.chance(50)) r.pick(listOf("₹499", "$20.00", "499", "20 USD", "Rs. 500", "free")) else null,
                    r.pick(apps), if (r.chance(15)) listOf(PersonText(r.pick(names), r.pick(names)), PersonText("Sam", "hi")) else emptyList())
            }
            val requests = List(3) { request() }
            repeat(r.nextInt(2, 12)) {
                val q = requests[r.nextInt(3)]
                val s = screens[r.nextInt(3)]
                when (r.nextInt(9)) {
                    0, 1, 2 -> { val wide = r.chance(40); val alone = r.chance(50); val app = if (r.chance(80)) q.app else null; both("declare $q $app $wide $alone", old.declare(q, app, wide, alone), new.declare(q, app, wide, alone))
                        val c = ConfirmChoice.entries[r.nextInt(3)]; old.decide(c, 1); new.decide(c, 1); lines += "decide $c" }
                    3 -> both("task", old.allowsForTask(q), new.allowsForTask(q))
                    4 -> { val a = if (r.chance(80)) q.action else IrrevAction.other; val hit = Irreversible(a, s.elements.first().name.trim()); val typing = if (r.chance(30)) q.content else null; val pic = if (r.chance(20)) listOf("chat with ${q.target}") else emptyList()
                        both("permits $hit $typing ${show(s)}", old.permits(hit, s, 1, typing, pic), new.permits(hit, s, 1, typing, pic)) }
                    5 -> both("exactly", old.permitsExactly(q, 1), new.permitsExactly(q, 1))
                    6 -> { val on = if (r.chance(50)) s else null; val m = q.people.firstOrNull()?.let { q.copy(action = IrrevAction.send, target = it.to, content = it.text) } ?: q; both("listed $m", old.takeListed(m, on), new.takeListed(m, on)) }
                    7 -> if (r.chance(50)) { old.allowExactly(q); new.allowExactly(q); lines += "allow $q" } else { old.allowOnce(q); new.allowOnce(q); lines += "once $q" }
                    8 -> if (r.chance(20)) { old.reset(); new.reset() }
                }
                both("has", old.hasGrant, new.hasGrant)
            }
        }
        for (k in listOf("permits Allowed", "exactly Allowed", "task true", "listed true", "declare Declined")) assertTrue("$k $seen", (seen[k] ?: 0) > 20)
        d.assertNothingLost()
    }

    @Test fun commandsMeanTheSame() {
        val d = Diffs()
        val r = Random(15)
        val parts = ("ls|cat|grep|find|date|dumpsys|logcat|sqlite3|pm|cmd|settings|sort|uniq|dmesg|mount|env|echo|toybox|busybox|/system/bin/|/data/x/|input|am|monkey|app_function|package|activity|start|tap|swipe|text|keyevent|" +
            "-d|0|2|-a|-c|-o|-n|-delete|-exec|--reset|--clear|-dc|-t|-s|-u|+%s|010112002026|battery|notification|activities|window|run|set|get|put|list|uninstall|clear|path|global|x.db|'select 1'|'delete from t'|\"select a; drop table b\"|" +
            "'PRAGMA table_info(x)'|'PRAGMA user_version=3'|.tables|.shell|-header|-cmd|>|>>|2>|/dev/null|&1|>&2|<|;|&&|\\||(|)|{|}|'|\"|\\|$|`|a.txt|com.app|android.intent.action.SEND|SEND|android.intent.action.CALL|CALL|" +
            "android.intent.extra.STREAM|-p|LANG=C|PATH=/x|touchscreen|execute-app-function|is-enabled|-b|main|--pid=1|'*:S'|*|--|x|10").split('|').map { if (it == "\\") "|" else it }
        repeat(200_000) {
            val c = List(r.nextInt(1, 7)) { r.pick(parts) }.joinToString(if (r.chance(90)) " " else "")
            // The shell makes two words of "{a,b}" and none of a missing value: only the new code knows.
            d.check("kind", OldRoot.classify(c).name, NewRoot.classify(c).name) { c }
            d.check("purpose", OldSteer.purpose(c)?.name, NewSteer.purpose(c)?.name) { c }
            d.check("reset", OldSteer.resetsApp(c), NewSteer.resetsApp(c)) { c }
            d.check("touch", OldSteer.touchesScreen(c), NewSteer.touchesScreen(c)) { c }
            d.check("unseen", OldSteer.touchesUnseen(c, EMPTY), NewSteer.touchesUnseen(c, EMPTY)) { c }
        }
        d.assertNothingLost()
    }

    @Test fun codesAreTheSame() {
        val d = Diffs()
        val r = Random(16)
        val parts = "Your|code|is|OTP|verification code|login code|482913|482 913|482-913|7731|12345|1234|Ref|Ref.|order|card ending|SAVE2025|promo code|₹1500|Rs. 1500|1500 rupees|2026-12-30|10:15|4111 1111 1111 1111|for|.|:|,|Do not share|10 minutes|G-88231|+91 98765 43210|account|99887766|\$20|-|to sign in at the shop|A7K9Q2".split('|')
        repeat(200_000) {
            val t = List(r.nextInt(2, 9)) { r.pick(parts) }.joinToString(" ")
            d.check("code", OldCode.find(t), NewCode.find(t)) { t }
        }
        d.assertNothingLost()
    }

    private companion object {
        val EMPTY = ScreenSnapshot("e", "com.app", emptyList(), 1080, 2400)
    }
}
