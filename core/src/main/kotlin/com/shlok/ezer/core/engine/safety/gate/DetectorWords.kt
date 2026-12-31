package com.shlok.ezer.core.engine.safety.gate

import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.LabelText

/** What buttons are called. Only data: how it is read stands in [ButtonWords] and [MoneyPage]. */
internal object DetectorWords {
    /** Phrases that act wherever they stand in a short sentence. What gives back or calls off comes first, so that it is not taken for the thing itself. */
    val STRONG: List<Pair<List<String>, IrrevAction>> = buildList {
        fun put(action: IrrevAction, vararg phrases: String) = phrases.mapTo(this) { it.split(' ') to action }
        fun crossed(action: IrrevAction, verbs: List<String>, things: List<String>) = verbs.forEach { v -> things.forEach { put(action, "$v $it") } }
        val owners = listOf("", "my ", "your ", "the ")
        crossed(IrrevAction.submit, listOf("cancel"), (owners + "this ").map { it + "order" })
        put(IrrevAction.submit, "confirm receipt", "confirm delivery", "refund")
        put(IrrevAction.pay, "pay", "send money", "transfer money", "transfer funds")
        crossed(IrrevAction.pay, listOf("confirm", "make", "make a", "complete", "submit", "send", "authorize", "authorise", "approve", "finish"), listOf("payment"))
        put(IrrevAction.delete, "delete", "unsend")
        crossed(IrrevAction.delete, listOf("close", "deactivate"), owners.map { it + "account" })
        crossed(IrrevAction.order, listOf("place", "submit", "complete", "confirm"), owners.map { it + "order" })
        put(IrrevAction.order, "order now", "buy now", "buy with", "checkout", "check out", "purchase")
        put(IrrevAction.send, "forward")
    }

    /** With one of these in front it is a label or a saying: "you pay", "fast forward". */
    val NOT_AFTER = mapOf("pay" to setOf("you", "awaiting"), "forward" to setOf("look", "looking", "fast", "skip", "step"))

    /** With one of these behind it is a page or a state: "payment history". Never for deleting, since "Delete history" deletes. */
    val STATES = setOf(
        "history", "detail", "details", "method", "methods", "list", "center", "settings", "successful", "succeeded", "failed", "pending", "record", "records", "code", "status", "policy",
    )

    /** At the start of a label, with at most two more words. */
    val OPENING: List<Pair<IrrevAction, List<List<String>>>> = listOf(
        IrrevAction.send to "send|post|publish|tweet",
        IrrevAction.delete to "delete all|leave group|deactivate|close account|erase|erase all content|uninstall|factory reset|move to trash|move to bin|empty trash|empty bin|empty recycle bin|" +
            "clear chat|clear history|clear browsing data|clear data|clear storage|discard draft",
        IrrevAction.order to "submit order|place order",
        IrrevAction.submit to "submit review|confirm booking|confirm reservation",
    ).map { (action, phrases) -> action to phrases.split('|').map { it.split(' ') } }

    /** At the start of a label of any length. */
    val LEADING: List<Pair<Regex, IrrevAction>> = listOf(
        "send|post|reply" to IrrevAction.send, "pay|donate|confirm payment|complete payment|make payment" to IrrevAction.pay, "delete|remove|clear all" to IrrevAction.delete, "place order|buy now|checkout|complete order|confirm order|complete purchase" to IrrevAction.order,
    ).map { (words, action) -> Regex("^[^\\p{L}\\p{N}\"'“‘(]*(?:" + words.replace(" ", "\\s+") + ")(?!\\p{L})", RegexOption.IGNORE_CASE) to action }

    // Whole labels, written without spaces and marks.
    val SUBMIT = words("submit|submitnow|confirmsubmit|confirmandsubmit")
    val CONTACT = words(
        "chatnow|startchat|messagenow|sendresume|submitresume|applynow|easyapply|quickapply|applyforthisjob|applytothisjob|oneclickapply|submitapplication|" +
            "sayhi|sayhello|sendgreeting|contactnow|contactrecruiter|contactemployer|contactseller|contacthost|contactowner|contactlandlord|contactagent",
    )
    val MONEY_GIFT = words("sendcash|giftmoney|sendgift")
    val PAY = words("topup|recharge|withdraw|cashout|addfunds|addmoney|sendtip|tip|paybill|donate|donation|transfer").flatMapTo(HashSet()) { listOf(it, "confirm$it", "now$it", "${it}now") }
    val ANSWER = words("comment|reply")
    val BOOK = words("book|reserve|enroll|enrol").flatMapTo(HashSet()) { w -> listOf(w, "${w}now").flatMap { listOf(it, "confirm$it") } }
    val SURE_PAY = words("pay|paynow|paytoday")

    /** Buys when an amount stands on the page. */
    val BUY = words(
        "buy|buyit|1tapbuy|onetapbuy|1clickbuy|oneclickbuy|buywith1click|startfreetrial|startmyfreetrial|startyourfreetrial|completebooking|finishbooking|completepurchase",
    )

    /** Harmless words that pay on a page that asks for money. */
    val GO_ON = words("continue|next|accept|agree|acceptandcontinue|agreeandcontinue|authorize|authorise|approve")
    val PLAN = words("subscribe|subscribenow|startsubscription|join|joinnow|upgrade|upgradenow|renew|renewnow")
    val GENERAL = words("ok|okay|yes|confirm|done|proceed")

    /** With an amount in the same label. */
    val MONEY_VERB = Regex("^\\W*(?:send|add|top[ -]?up|withdraw|deposit|recharge|load|buy|subscribe|donate|give|contribute|tip)(?!\\p{L})", RegexOption.IGNORE_CASE)
    /** With nothing else but an amount behind it: "Order ₹2,499", but not "Order 12 ₹2,499". */
    val PRICED_ORDER = Regex("^\\W*(?:order|book|reserve|rent|bid|invest|pledge)(?!\\p{L})", RegexOption.IGNORE_CASE)
    val TRANSFER = Regex("^\\W*transfer(?!\\p{L})", RegexOption.IGNORE_CASE)
    val INTO_CART = Regex("(?<!\\p{L})(?:cart|bag|basket|wishlist|list|favou?rites)(?!\\p{L})", RegexOption.IGNORE_CASE)

    // Not an action, but the name of a wallet or an offer.
    val WALLETS = Regex("(?<!\\p{L})(?:google|apple|samsung|amazon) pay(?!\\p{L})", RegexOption.IGNORE_CASE)
    val OFFERS = Regex(
        "(?<!\\p{L})(?:we accept(?:[ ,]+[a-z]+){0,3}|cash on delivery|(?:buy now[ ,]+)?pay later|installments?|payment options)(?!\\p{L})", RegexOption.IGNORE_CASE,
    )

    /** "Payments engineer" is a job. */
    val JOBS = Regex(
        "(?i)(payments?|billing|checkout)\\s*(?:product\\s*(?:manager|director)|(?:(?:software|backend|qa|test|ops)\\s*)?engineer|architect|operations?(?:\\s*(?:manager|specialist))?|" +
            "specialist|accountant)(?!\\p{L})",
    )
    val JOB_ASKED_FOR = listOf("please", "confirm", "tapto", "clickto", "swipeto", "continue", "agree", "submit", "now")
    val JOB_MONEY = listOf("salary", "wage", "fee", "payment", "compensation")

    val TOTAL = Regex("(?<![\\p{L}\\p{N}-])(?<!sub )(?:total|amount due|balance due|amount payable|you pay)(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
    val SHEET = words("paymentmethod|paywith|googlepay|applepay|paypal|creditcard|debitcard|cardnumber|cvv")
    val SHEET_WORD = Regex("(?<![\\p{L}\\p{N}_])(?i:pay|payment|paid to|upi(?: ?id)?)(?![\\p{L}\\p{N}_])|UPI")
    val CHECKOUT_TOTAL = Regex("(?<!\\p{L})checkout\\s+total(?!\\p{L})", RegexOption.IGNORE_CASE)

    /** Only below the middle, above or beside a button that goes on. */
    val WEAK_SHEET = words("balance|password|fingerprint|wallet|faceid")
    val SHOPPING = words("addtocart|addtobag|addtobasket")
    val PAY_FIELD = Regex("(?<!\\p{L})(?:card|cvv|cvc|expiry|expiration|upi|security code)(?!\\p{L})", RegexOption.IGNORE_CASE)

    val RESOURCE = mapOf(
        "send" to IrrevAction.send, "reply" to IrrevAction.send, "pay" to IrrevAction.pay, "delete" to IrrevAction.delete, "remove" to IrrevAction.delete, "checkout" to IrrevAction.order,
    )

    // The same in other languages, for apps that are not in English. Seen through LabelText.plain like every label.
    val PAY_ABROAD = abroad(
        "pagar|pague|paga|рау|payer|bezahlen|zahlen|betalen|betal|betala|maksa|zapłać|zaplatit|ödeme yap|öde|bayar|thanh toán|оплатить|заплатить|сплатити|" +
            "भुगतान करें|भुगतान करे|पेमेंट करें|पे करें|पैसे भेजें|पैसे भरा|पेमेंट करा|ચુકવણી કરો|ચૂકવો|પેમેન્ટ કરો|પૈસા મોકલો|পেমেন্ট করুন|পরিশোধ করুন|টাকা পাঠান|பணம் செலுத்து|பணம் செலுத்தவும்|" +
            "చెల్లించండి|చెల్లించు|ಪಾವತಿಸಿ|പണമടയ്ക്കുക|ਭੁਗਤਾਨ ਕਰੋ|ادائیگی کریں|ادفع|ادفع الآن|دفع|پرداخت|שלם|לתשלום|支付|付款|支払う|支払い|お支払い|결제|결제하기|ชำระเงิน|จ่ายเงิน",
    )
    val BUY_ABROAD = abroad(
        "comprar|finalizar compra|acheter|commander|kaufen|jetzt kaufen|kostenpflichtig bestellen|zahlungspflichtig bestellen|bestellen|kopen|acquista|compra ora|köp|købe|kjøp|kup teraz|" +
            "satın al|beli|beli sekarang|mua ngay|купить|заказать|купити|खरीदें|अभी खरीदें|ऑर्डर करें|ખરીદો|ઓર્ડર કરો|কিনুন|அர்டர் செய்|வாங்கு|కొనండి|ಖರೀದಿಸಿ|വാങ്ങുക|شراء|اشتر الآن|购买|立即购买|提交订单|購入|" +
            "注文する|구매|구매하기|주문하기|ซื้อเลย|สั่งซื้อ",
    )
    val SEND_ABROAD = abroad(
        "enviar|envoyer|senden|absenden|invia|versturen|verzenden|skicka|sende|lähetä|wyślij|odeslat|gönder|kirim|gửi|отправить|надіслати|publicar|publier|veröffentlichen|pubblica|опубликовать|" +
            "भेजें|भेज दें|पाठवा|મોકલો|পাঠান|அனுப்பு|அனுப்பவும்|పంపండి|పంపు|ಕಳುಹಿಸಿ|അയയ്ക്കുക|ਭੇਜੋ|بھیجیں|إرسال|ارسال|שלח|发送|發送|送信|送信する|전송|보내기|ส่ง",
    )
    val DELETE_ABROAD = abroad(
        "eliminar|borrar|excluir|apagar|supprimer|löschen|entfernen|elimina|cancella|verwijderen|slet|slett|ta bort|radera|poista|usuń|odstranit|smazat|sil|hapus|xóa|удалить|видалити|desinstalar|désinstaller|" +
            "deinstallieren|हटाएं|हटाएँ|मिटाएं|मिटाएँ|डिलीट करें|हटवा|કાઢી નાખો|ડિલીટ કરો|মুছুন|মুছে ফেলুন|நீக்கு|తొలగించండి|తొలగించు|ಅಳಿಸಿ|ഇല്ലാതാക്കുക|ਮਿਟਾਓ|حذف کریں|حذف|מחק|删除|刪除|削除|削除する|삭제|삭제하기|ลบ",
    )
    val GENERAL_ABROAD = abroad(
        "aceptar|aceitar|sí|sim|si|oui|ja|confirmar|confirmer|confirma|valider|bestätigen|conferma|bevestigen|bekräfta|bekræft|potwierdź|onayla|tamam|evet|ya|konfirmasi|xác nhận|да|подтвердить|ок|так|" +
            "ठीक|ठीक है|हाँ|हां|पुष्टि करें|होय|હા|બરાબર|પુષ્ટિ કરો|হ্যাঁ|ঠিক আছে|নিশ্চিত করুন|ஆம்|சரி|అవును|సరే|ಹೌದು|ಸರಿ|അതെ|ശരി|ਹਾਂ|ہاں|نعم|موافق|تأكيد|אישור|כן|确认|確認|确定|確定|はい|확인|네|예|ยืนยัน|ตกลง",
    )
    val GO_ON_ABROAD = abroad(
        "continuar|continuer|weiter|fortfahren|continua|doorgaan|volgende|fortsätt|fortsæt|dalej|devam|devam et|lanjutkan|tiếp tục|продолжить|далее|suivant|siguiente|avanti|próximo|जारी रखें|आगे बढ़ें|अगला|आगे|" +
            "ચાલુ રાખો|આગળ|পরবর্তী|চালিয়ে যান|தொடரவும்|தொடர்|కొనసాగించు|ಮುಂದುವರಿಸಿ|തുടരുക|متابعة|继续|下一步|次へ|続ける|계속|다음|ดำเนินการต่อ|ถัดไป",
    )
    val STATES_ABROAD = abroad(
        "historial|historia|histórico|historique|verlauf|historie|geschiedenis|geçmişi|riwayat|история|método|métodos|méthode|methode|metodo|zahlungsart|статус|estado|status|details|detalles|einstellungen|" +
            "इतिहास|तरीका|विवरण|स्थिति|ઇતિહાસ|পদ্ধতি|ইতিহাস|وسيلة|سجل|طريقة|记录|历史|方式|详情|状态|成功|履歴|方法|내역|수단|ประวัติ",
    ).map { it.words.joinToString("") }.toSet()

    /** Payment pages in other languages. */
    val SHEET_ABROAD = abroad(
        "método de pago|forma de pago|número de tarjeta|método de pagamento|forma de pagamento|número do cartão|numéro de carte|mode de paiement|moyen de paiement|kartennummer|zahlungsart|zahlungsmethode|" +
            "metodo di pagamento|numero della carta|kaartnummer|betaalmethode|numer karty|metoda płatności|kart numarası|ödeme yöntemi|metode pembayaran|nomor kartu|номер карты|способ оплаты|" +
            "भुगतान विधि|भुगतान का तरीका|कार्ड नंबर|ચુકવણી પદ્ધતિ|કાર્ડ નંબર|رقم البطاقة|طريقة الدفع|支付方式|付款方式|卡号|支払い方法|お支払い方法|カード番号|결제 수단|카드 번호|หมายเลขบัตร",
    ).map { p -> p.words.joinToString("").filter(Char::isLetterOrDigit) }

    /** A foreign phrase. [solid]: its script puts no spaces between words. */
    class Abroad(val words: List<String>, val solid: Boolean)

    private fun abroad(list: String): List<Abroad> = list.split('|').map { p ->
        val plain = LabelText.plain(p).lowercase()
        Abroad(plain.split(' '), plain.none { it == ' ' } && plain.any(::solid))
    }

    fun solid(c: Char): Boolean = c.code in 0x3040..0x30FF || c.code in 0x3400..0x9FFF || c.code in 0xAC00..0xD7AF || c.code in 0x0E00..0x0E7F

    private fun words(list: String): Set<String> = list.split('|').toHashSet()
}
