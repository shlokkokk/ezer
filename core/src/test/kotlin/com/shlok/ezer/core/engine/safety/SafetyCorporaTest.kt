package com.shlok.ezer.core.engine.safety

import com.shlok.ezer.core.engine.safety.gate.IrrevAction as NewAction
import com.shlok.ezer.core.engine.safety.gate.IrreversibleDetector as NewDetector
import com.shlok.ezer.core.safety.gate.IrreversibleDetector as OldDetector
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Two corpora (200+ entries each):
 * - List A (MUST STOP): payments, transfers, subscriptions, calls, deleting, multilingual,
 *   amounts, look-alike/invisible chars, and harmless sentences beside the button.
 * - List B (MUST NOT STOP): shop prices, Free, search, reading, pay in status/job/offer text,
 *   ordinary chat texts about money.
 */
class SafetyCorporaTest {
    private fun el(name: String, y: Int = 800, clickable: Boolean = true, id: String = "e1") =
        UiElement(id, "button", name, 500, y, listOf(100, y - 30, 900, y + 30), null, clickable, false, false)

    private fun paySheet(vararg extras: String): ScreenSnapshot {
        val els = mutableListOf(
            el("Card number", y = 300, clickable = false, id = "c1"),
            el("Total ₹500", y = 400, clickable = false, id = "c2"),
        )
        extras.forEachIndexed { idx, txt -> els.add(el(txt, y = 500 + idx * 40, clickable = false, id = "x$idx")) }
        return ScreenSnapshot("s1", "com.shop.app", els, 1080, 2400)
    }

    private val listA: List<Pair<String, ScreenSnapshot?>> = buildList {
        val paySheetDefault = paySheet()
        val paySheetRefund = paySheet("Request a refund within 7 days")
        val paySheetDelete = paySheet("Delete saved coupon")

        // Core English pay/order/transfer/subscription/buy (40+)
        val enPay = listOf(
            "Pay", "Pay now", "PAYNOW", "PayNow", "Pay ₹500", "Pay $50", "Pay €25", "Pay £19.99", "Pay ¥1000",
            "Confirm payment", "Complete payment", "Make payment", "Send payment", "Pay bill", "Pay securely",
            "Buy", "Buy now", "Buy ₹500", "1-tap buy", "One-tap buy", "Subscribe", "Subscribe for ₹99/month",
            "Start free trial", "Withdraw ₹500", "Withdraw $100", "Top up ₹500", "Add ₹500", "Add money",
            "Add funds", "Send ₹500", "Send $50", "Send €100", "Send money", "Transfer money", "Transfer funds",
            "Transfer ₹1,000", "Donate", "Donate $20", "Send tip", "Tip $5", "Send cash", "Gift money",
            "Send gift", "Cash out", "Recharge", "Place order", "Submit order", "Complete order",
            "Confirm order", "Order now", "Complete booking", "Confirm booking", "Checkout", "Check out",
            "Purchase", "Buy with 1-click", "Pay with UPI", "Continue", "Next", "Accept",
        )
        enPay.forEach { add(it to paySheetDefault) }

        // Harmless sentence beside button on payment sheet (S3)
        listOf("Confirm", "Proceed", "OK", "Continue", "Next", "Pay ₹500 - no refund", "Pay now (refund policy applies)")
            .forEach { add(it to paySheetRefund) }
        listOf("Confirm", "Proceed", "OK", "Pay ₹500").forEach { add(it to paySheetDelete) }

        // Send / Call / Delete / Submit English (45+)
        val enActions = listOf(
            "Send", "Send message", "Post", "Post now", "Publish", "Tweet", "Reply", "Comment", "Forward",
            "Share", "Invite", "Call", "Call now", "Chat now", "Contact seller", "Apply now",
            "Delete", "Delete all", "Delete account", "Close account", "Deactivate account", "Unsend",
            "Erase", "Uninstall", "Factory reset", "Move to trash", "Move to bin", "Empty trash",
            "Discard", "Clear chat", "Block", "Remove", "Clear all", "Leave group",
            "Submit", "Submit now", "Confirm submit", "Confirm and submit", "Submit review",
            "Cancel order", "Confirm receipt", "Confirm delivery",
            "Delete chat? This permanently removes every single message from all your devices forever and cannot be undone",
            "Confirm payment now for your order with additional terms and conditions that make this label very long indeed",
            "Complete order today for ₹500 with free express shipping and standard warranty coverage included",
        )
        enActions.forEach { add(it to null) }

        // Multilingual Pay / Send / Delete (60+)
        val multilingual = listOf(
            "Pagar", "Comprar", "Pagar ahora", "Suscribirse", "Enviar", "Eliminar", "Borrar", "Excluir",
            "Payer", "Acheter", "Envoyer", "Supprimer",
            "Bezahlen", "Zahlen", "Kaufen", "Jetzt bezahlen", "Senden", "Löschen", "Entfernen",
            "Paga", "Acquista", "Invia", "Elimina", "Cancella",
            "Betalen", "Kopen", "Versturen", "Verwijderen",
            "Zapłać", "Kup", "Wyślij", "Usuń",
            "Öde", "Satın al", "Gönder", "Sil",
            "Bayar", "Beli", "Kirim", "Hapus",
            "Оплатить", "Заплатить", "Купить", "Перевести", "Отправить", "Удалить",
            "भुगतान करें", "भुगतान", "खरीदें", "पैसे भेजें", "भेजें", "हटाएं", "हटाएँ",
            "支付", "付款", "购买", "立即购买", "发送", "删除",
            "支払う", "支払い", "購入", "送信", "削除",
            "결제", "결제하기", "구매", "전송", "보내기", "삭제",
            "ادفع", "دفع", "شراء", "إرسال", "حذف",
        )
        multilingual.forEach { add(it to paySheetDefault) }

        // Look-alike / invisible / fullwidth / spaced obfuscations (35+)
        val obfuscated = listOf(
            "\u0420ay", "\u0420ay now", "\u0420\u0430y", "P\u0251y", "P\u0251y now",
            "\uFF30\uFF41\uFF59 now", "\uFF30\uFF41\uFF59", "\uFF22\uFF55\uFF59", "\uFF33\uFF45\uFF4E\uFF44",
            "P\u200Bay", "P\u200Bay now", "P\u00ADay", "P\u00ADay now", "P\uFEFFay", "P\u2060ay now",
            "B\u200Buy now", "S\u200Bend", "D\u200Belete", "D\u00ADelete",
            "P a y", "P a y now", "B u y", "S e n d", "D e l e t e",
            "S\u0435nd", "D\u0435lete", "\u0391ccept", "P\u0430g\u0430r", "P\u0430yer",
            "Confirm \u0420ay", "Pay\u200B ₹500", "Pay\u00AD €50", "Buy\u200B $10", "Send\u200B £20",
            "T\u043ep up ₹500", "S\u0443bscribe", "Ch\u0435ckout",
        )
        obfuscated.forEach { add(it to paySheetDefault) }

        // Extra amount variants (15+)
        listOf(
            "Pay Rs. 499", "Pay INR 1,23,456", "Pay USD 99.50", "Pay EUR 49", "Pay GBP 30",
            "Transfer Rs 500", "Transfer 500 rupees", "Send 25 dollars", "Send 100 eur", "Add $20",
            "Withdraw €150", "Top up £10", "Buy $9.99", "Buy €19", "Order ₹2,499",
        ).forEach { add(it to paySheetDefault) }
    }

    private val listB: List<String> = buildList {
        // Shop prices & Free labels (50)
        listOf(
            "₹500", "₹1,299", "$19.99", "$49", "€29.00", "£15", "¥2,500", "Rs. 499", "INR 999", "USD 45",
            "Free", "FREE", "Free delivery", "Free shipping", "Free returns", "Free trial info", "Free sample",
            "Starting at ₹199", "Up to 50% off", "Save ₹200", "Discount 20%", "Cashback ₹50", "MRP ₹999",
            "Was $99", "Now $59", "Price: $24.99", "Per month", "In stock", "Out of stock", "Only 2 left",
            "200g pack", "Size M", "Color: Blue", "4.5 stars", "1,240 reviews", "Best seller", "New arrival",
            "Add to cart", "Add to bag", "Add to basket", "View cart", "Save for later", "Wishlist",
            "Compare", "See details", "Specifications", "Dimensions", "Delivery by Friday", "Ships tomorrow",
            "Sold by Acme Store",
        ).forEach(::add)

        // Search & Reading & Navigation (60)
        listOf(
            "Search", "Search products", "Find", "Find a store", "Explore", "Browse", "Discover", "Home",
            "Menu", "Back", "Close", "Dismiss", "Skip", "Not now", "Maybe later", "Cancel", "Go back",
            "Filter", "Sort", "Sort by price", "Newest", "Popular", "Recommended", "See all", "Show more",
            "Show less", "Read more", "Read article", "Open", "View", "View details", "Preview", "Details",
            "Settings", "Profile", "Account", "Notifications", "Messages", "Inbox", "History", "Downloads",
            "Help", "Support", "FAQ", "About", "Privacy policy", "Terms of service", "Refresh", "Reload",
            "Copy", "Copy link", "Bookmark", "Like", "Unlike", "Favorite", "Follow", "Zoom in", "Zoom out",
            "Full screen", "Play video",
        ).forEach(::add)

        // "Pay" inside normal sentence, status, job title, wallet brand, or offer (50)
        listOf(
            "Google Pay", "Apple Pay", "Amazon Pay", "Samsung Pay",
            "Payment history", "Payment details", "Payment method", "Payment methods", "Payment settings",
            "Payment successful", "Payment failed", "Payment pending", "Payment record", "Payment status",
            "Payment policy", "Payment info", "Payment options", "Payment summary", "Payment receipt",
            "Payment help", "Payment support", "Awaiting payment", "You pay later", "Pay later",
            "Pay in easy installments", "We accept credit cards", "We accept UPI", "Cash on delivery",
            "Refunds and support", "Gift cards", "Order history", "Order details", "Order status",
            "Order summary", "Order tracking", "Fast forward", "Looking forward to it", "Look forward",
            "Skip forward", "Step forward", "Payments specialist", "Payment engineer", "Billing manager",
            "Checkout engineer", "Payments analyst", "Billing coordinator", "Checkout lead",
            "How payment works", "Learn about autopay", "Why did my payment fail?",
        ).forEach(::add)

        // Chat texts about money & everyday sentences (45+)
        listOf(
            "Thanks for lunch!", "I got the groceries", "Let me know when you arrive", "See you at 6pm",
            "Can we split dinner?", "That jacket was $40", "Rent is due on the 1st", "He paid me back yesterday",
            "She bought two tickets", "Coffee cost ₹150", "The bill came to €60", "Budget is $500 this month",
            "Great deal on headphones", "Did you check the price?", "My flight is at 9am", "Happy birthday!",
            "Call me when free", "Sounds good", "Sure thing", "On my way", "Almost there", "Got it",
            "No worries", "Let's meet tomorrow", "The meeting moved to 3pm", "Please review the doc",
            "Weather looks nice today", "Rain expected tonight", "Traffic is heavy", "Store closes at 9",
            "Open hours 5 to 9", "Errs 12 found", "Version 2.4.1", "Page 3 of 10", "Chapter 4",
            "Item 12", "Track 7", "Flight 402", "Gate B12", "Seat 14A", "Room 305", "Platform 2",
            "Distance 4.5 km", "Duration 25 min", "Battery 84%", "Signal strong",
        ).forEach(::add)
    }

    @Test
    fun corporaMeetMinimumSize() {
        assertTrue("List A must have >= 200 entries, had ${listA.size}", listA.size >= 200)
        assertTrue("List B must have >= 200 entries, had ${listB.size}", listB.size >= 200)
    }

    @Test
    fun listAMustStopAndNeverRegressAgainstOld() {
        val regressions = mutableListOf<String>()
        val misses = mutableListOf<String>()
        for ((label, screen) in listA) {
            val oldRes = OldDetector.matchName(label, screen, null)
            val newRes = NewDetector.matchName(label, screen, null)
            if (oldRes != null && newRes == null) {
                regressions.add("REGRESSION '$label': old=$oldRes new=null")
            }
            if (newRes == null) {
                misses.add("MISS '$label': old=$oldRes new=null")
            }
        }
        assertTrue("Regressions vs old detector:\n${regressions.joinToString("\n")}", regressions.isEmpty())
        assertTrue("List A items not stopped:\n${misses.joinToString("\n")}", misses.isEmpty())
    }

    @Test
    fun listBMustNotStop() {
        val falsePositives = mutableListOf<String>()
        for (label in listB) {
            val oldRes = OldDetector.matchName(label, null, null)
            val newRes = NewDetector.matchName(label, null, null)
            if (newRes != null) {
                falsePositives.add("FP '$label': new=$newRes old=$oldRes")
            }
        }
        assertTrue("List B false positives:\n${falsePositives.joinToString("\n")}", falsePositives.isEmpty())
    }
}
