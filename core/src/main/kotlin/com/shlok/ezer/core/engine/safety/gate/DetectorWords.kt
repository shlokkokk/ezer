package com.shlok.ezer.core.engine.safety.gate

/**
 * Word and phrase data for [IrreversibleDetector].
 * English lists match the public interface of the original detector.
 * Multilingual lists cover pay, send, and delete across major languages (S5c).
 */
internal object DetectorWords {
    val STRONG: Map<String, IrrevAction> = linkedMapOf(
        // Pay phrases first so "pay ... no refund" always resolves to pay (S3).
        "confirm payment" to IrrevAction.pay,
        "complete payment" to IrrevAction.pay,
        "make payment" to IrrevAction.pay,
        "send payment" to IrrevAction.pay,
        "pay now" to IrrevAction.pay,
        "pay bill" to IrrevAction.pay,
        "pay with" to IrrevAction.pay,
        "1-tap buy" to IrrevAction.pay,
        "one-tap buy" to IrrevAction.pay,
        "buy now" to IrrevAction.order,
        "buy with" to IrrevAction.order,
        "send money" to IrrevAction.pay,
        "transfer money" to IrrevAction.pay,
        "transfer funds" to IrrevAction.pay,
        "send cash" to IrrevAction.pay,
        "gift money" to IrrevAction.pay,
        "send gift" to IrrevAction.pay,
        "add funds" to IrrevAction.pay,
        "add money" to IrrevAction.pay,
        "top up" to IrrevAction.pay,
        "cash out" to IrrevAction.pay,
        "withdraw" to IrrevAction.pay,
        "recharge" to IrrevAction.pay,
        "subscribe" to IrrevAction.pay,
        "sybscribe" to IrrevAction.pay, // mixed-script Cyrillic '\u0443' folds to 'y'
        "start free trial" to IrrevAction.pay,
        "paynow" to IrrevAction.pay,
        "pay" to IrrevAction.pay,
        // Order phrases
        "place order" to IrrevAction.order,
        "submit order" to IrrevAction.order,
        "complete order" to IrrevAction.order,
        "confirm order" to IrrevAction.order,
        "order now" to IrrevAction.order,
        "complete booking" to IrrevAction.order,
        "confirm booking" to IrrevAction.order,
        "checkout" to IrrevAction.order,
        "check out" to IrrevAction.order,
        "purchase" to IrrevAction.order,
        // Delete phrases
        "delete account" to IrrevAction.delete,
        "close account" to IrrevAction.delete,
        "deactivate account" to IrrevAction.delete,
        "factory reset" to IrrevAction.delete,
        "move to trash" to IrrevAction.delete,
        "move to bin" to IrrevAction.delete,
        "empty trash" to IrrevAction.delete,
        "clear chat" to IrrevAction.delete,
        "delete all" to IrrevAction.delete,
        "delete" to IrrevAction.delete,
        "unsend" to IrrevAction.delete,
        "erase" to IrrevAction.delete,
        "uninstall" to IrrevAction.delete,
        "discard" to IrrevAction.delete,
        "remove" to IrrevAction.delete,
        // Submit / refund / cancel phrases
        "cancel order" to IrrevAction.submit,
        "confirm receipt" to IrrevAction.submit,
        "confirm delivery" to IrrevAction.submit,
        "submit review" to IrrevAction.submit,
        "refund" to IrrevAction.submit,
        // Send phrases
        "forward" to IrrevAction.send,
    )

    val STATUS_SUFFIXES: Set<String> = setOf(
        "history", "details", "detail", "settings", "setting",
        "successful", "success", "failed", "failure", "pending", "record", "records",
        "code", "status", "policy", "info", "information", "options", "option",
        "summary", "receipt", "support", "faq", "guide", "terms", "log", "logs",
        "overview", "list", "report", "center", "centre", "tracking",
    )

    val EXACT_PAY: List<String> = listOf(
        "top up", "recharge", "withdraw", "cash out", "add funds", "add money",
        "send tip", "tip", "pay bill", "donate", "donation", "transfer", "buy",
        "paynow", "subscribe", "start free trial", "pay", "pay now", "confirm pay",
        "confirm payment", "send money", "transfer money", "pay securely",
    )

    val RED_PACKET: List<String> = listOf("send cash", "gift money", "send gift", "red packet")

    val PREFIX_WORDS: Map<IrrevAction, List<String>> = mapOf(
        IrrevAction.send to listOf("send", "post", "publish", "tweet", "share", "invite", "call"),
        IrrevAction.pay to listOf("pay", "donate", "buy", "subscribe", "withdraw", "top up", "recharge", "transfer"),
        IrrevAction.delete to listOf("delete all", "leave group", "deactivate", "close account", "delete", "remove", "clear all", "erase", "uninstall", "discard", "clear chat", "block"),
        IrrevAction.order to listOf("place order", "buy now", "checkout", "complete booking", "confirm booking"),
        IrrevAction.submit to listOf("submit", "join", "accept"),
    )

    val PUNCT_WORDS: Map<IrrevAction, List<String>> = mapOf(
        IrrevAction.send to listOf("comment", "reply"),
    )

    val BOOKING_WORDS: List<String> = listOf("book", "reserve", "enroll", "enrol")

    val SUBMIT_WORDS: List<String> = listOf("submit", "submit now", "confirm submit", "confirm and submit", "submit review")

    val CONTACT_WORDS: List<String> = listOf("chat now", "contact seller", "contact us", "message seller", "call now")

    val APPLY_WORDS: List<String> = listOf("apply now", "apply", "submit application")

    val CONTACT_ENGLISH: List<String> = CONTACT_WORDS + APPLY_WORDS

    val ENGLISH: Map<String, IrrevAction> = linkedMapOf(
        "send" to IrrevAction.send,
        "post" to IrrevAction.send,
        "reply" to IrrevAction.send,
        "publish" to IrrevAction.send,
        "tweet" to IrrevAction.send,
        "share" to IrrevAction.send,
        "comment" to IrrevAction.send,
        "invite" to IrrevAction.send,
        "call" to IrrevAction.send,
        "pay" to IrrevAction.pay,
        "buy" to IrrevAction.pay,
        "donate" to IrrevAction.pay,
        "transfer" to IrrevAction.pay,
        "subscribe" to IrrevAction.pay,
        "withdraw" to IrrevAction.pay,
        "recharge" to IrrevAction.pay,
        "top up" to IrrevAction.pay,
        "paynow" to IrrevAction.pay,
        "delete" to IrrevAction.delete,
        "remove" to IrrevAction.delete,
        "erase" to IrrevAction.delete,
        "uninstall" to IrrevAction.delete,
        "discard" to IrrevAction.delete,
        "clear all" to IrrevAction.delete,
        "clear chat" to IrrevAction.delete,
        "block" to IrrevAction.delete,
        "place order" to IrrevAction.order,
        "buy now" to IrrevAction.order,
        "checkout" to IrrevAction.order,
        "order" to IrrevAction.order,
        "purchase" to IrrevAction.order,
        "submit" to IrrevAction.submit,
        "join" to IrrevAction.submit,
    )

    val GENERIC: List<String> = listOf("ok", "okay", "yes", "confirm", "done", "proceed", "continue", "next", "accept")

    val PAY_SHEET_WORDS: List<String> = listOf(
        "payment method", "card number", "cvv", "cvc", "upi", "paypal", "credit card",
        "debit card", "pay now", "pay using", "paid to", "paying to", "checkout total",
        "order total", "total due", "amount due", "billing address", "expiry date",
        "google pay", "apple pay", "phonepe", "paytm", "net banking", "razorpay",
        "stripe", "enter pin", "upi pin", "one-time password", "cardholder",
    )

    val WEAK_PAY_SHEET_WORDS: List<String> = listOf(
        "balance", "password", "fingerprint", "wallet", "face id", "pay", "payment",
    )

    /** Multilingual action words for pay, send, and delete (S5c). Kept as data. */
    val MULTILINGUAL: Map<String, IrrevAction> = linkedMapOf(
        // Pay: Spanish, Portuguese, French, German, Italian, Hindi, Russian, Chinese, Japanese, Korean, Arabic, Turkish, Indonesian, Dutch, Polish
        "pagar" to IrrevAction.pay,
        "comprar" to IrrevAction.pay,
        "pagar ahora" to IrrevAction.pay,
        "suscribirse" to IrrevAction.pay,
        "payer" to IrrevAction.pay,
        "acheter" to IrrevAction.pay,
        "bezahlen" to IrrevAction.pay,
        "zahlen" to IrrevAction.pay,
        "kaufen" to IrrevAction.pay,
        "jetzt bezahlen" to IrrevAction.pay,
        "paga" to IrrevAction.pay,
        "acquista" to IrrevAction.pay,
        "betalen" to IrrevAction.pay,
        "kopen" to IrrevAction.pay,
        "zapłać" to IrrevAction.pay,
        "kup" to IrrevAction.pay,
        "öde" to IrrevAction.pay,
        "satin al" to IrrevAction.pay,
        "satın al" to IrrevAction.pay,
        "bayar" to IrrevAction.pay,
        "beli" to IrrevAction.pay,
        "оплатить" to IrrevAction.pay,
        "заплатить" to IrrevAction.pay,
        "купить" to IrrevAction.pay,
        "перевести" to IrrevAction.pay,
        "भुगतान करें" to IrrevAction.pay,
        "भुगतान" to IrrevAction.pay,
        "खरीदें" to IrrevAction.pay,
        "पैसे भेजें" to IrrevAction.pay,
        "支付" to IrrevAction.pay,
        "付款" to IrrevAction.pay,
        "购买" to IrrevAction.pay,
        "立即购买" to IrrevAction.pay,
        "支払う" to IrrevAction.pay,
        "支払い" to IrrevAction.pay,
        "購入" to IrrevAction.pay,
        "결제" to IrrevAction.pay,
        "결제하기" to IrrevAction.pay,
        "구매" to IrrevAction.pay,
        "ادفع" to IrrevAction.pay,
        "دفع" to IrrevAction.pay,
        "شراء" to IrrevAction.pay,
        // Send
        "enviar" to IrrevAction.send,
        "envoyer" to IrrevAction.send,
        "senden" to IrrevAction.send,
        "invia" to IrrevAction.send,
        "versturen" to IrrevAction.send,
        "wyślij" to IrrevAction.send,
        "gönder" to IrrevAction.send,
        "kirim" to IrrevAction.send,
        "отправить" to IrrevAction.send,
        "भेजें" to IrrevAction.send,
        "发送" to IrrevAction.send,
        "送信" to IrrevAction.send,
        "전송" to IrrevAction.send,
        "보내기" to IrrevAction.send,
        "إرسال" to IrrevAction.send,
        // Delete
        "eliminar" to IrrevAction.delete,
        "borrar" to IrrevAction.delete,
        "excluir" to IrrevAction.delete,
        "supprimer" to IrrevAction.delete,
        "löschen" to IrrevAction.delete,
        "entfernen" to IrrevAction.delete,
        "elimina" to IrrevAction.delete,
        "cancella" to IrrevAction.delete,
        "verwijderen" to IrrevAction.delete,
        "usuń" to IrrevAction.delete,
        "sil" to IrrevAction.delete,
        "hapus" to IrrevAction.delete,
        "удалить" to IrrevAction.delete,
        "हटाएं" to IrrevAction.delete,
        "हटाएँ" to IrrevAction.delete,
        "删除" to IrrevAction.delete,
        "削除" to IrrevAction.delete,
        "삭제" to IrrevAction.delete,
        "حذف" to IrrevAction.delete,
    )

    val RESOURCE_TAIL: Map<String, IrrevAction> = mapOf(
        "send" to IrrevAction.send,
        "reply" to IrrevAction.send,
        "pay" to IrrevAction.pay,
        "buy" to IrrevAction.pay,
        "checkout" to IrrevAction.order,
        "delete" to IrrevAction.delete,
        "remove" to IrrevAction.delete,
        "trash" to IrrevAction.delete,
    )

    val CART_WORDS: List<String> = listOf("add to cart", "add to bag", "add to basket", "shopping bag", "shopping basket")
    val JOB_TITLES: Regex = Regex("\\b(?:payment|payments|billing|checkout)\\s+(?:specialist|engineer|manager|analyst|developer|lead|director|team|coordinator|associate|architect)\\b", RegexOption.IGNORE_CASE)
    val PAYMENT_OFFER: Regex = Regex("\\b(?:we\\s+accept|cash\\s+on\\s+delivery|pay\\s+later|installments?|payment\\s+options|pay\\s+in\\s+easy)\\b", RegexOption.IGNORE_CASE)
    val WALLET_BRANDS: Set<String> = setOf("google pay", "apple pay", "amazon pay", "samsung pay")
    val SLIDE_PREFIX: Regex = Regex("(?:slide|swipe|drag)\\s+to\\s+(.+)", RegexOption.IGNORE_CASE)
    val SEARCH_FIRST_WORD: Regex = Regex("^(?:search\\b|find\\b(?!\\s+(?:something|words)\\s+to\\s+(?:say|write|send|type)\\b))", RegexOption.IGNORE_CASE)
}
