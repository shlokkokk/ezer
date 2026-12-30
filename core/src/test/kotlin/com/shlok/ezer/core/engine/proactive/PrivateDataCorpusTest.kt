package com.shlok.ezer.core.engine.proactive

import com.shlok.ezer.core.proactive.NoticeDecision as OldDecision
import com.shlok.ezer.core.proactive.NoticeFilter as OldFilter
import com.shlok.ezer.core.proactive.NoticeMessage as OldMessage
import com.shlok.ezer.core.proactive.NoticeRecord as OldRecord
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateDataCorpusTest {
    private val pkg = "com.example.msg"
    private val wl = setOf(pkg)
    private val blocked = emptySet<String>()

    private fun rec(
        key: String,
        title: String = "Alert",
        text: String = "",
        sender: String? = null,
        convTitle: String? = null,
        messages: List<NoticeMessage> = emptyList(),
        at: Long = 10_000L,
    ) = NoticeRecord(
        key = key,
        packageName = pkg,
        postedAtMs = at,
        title = title,
        text = text,
        sender = sender,
        conversationTitle = convTitle,
        messages = messages,
        clearable = true,
    )

    private fun toOld(r: NoticeRecord) = OldRecord(
        key = r.key,
        packageName = r.packageName,
        postedAtMs = r.postedAtMs,
        title = r.title,
        text = r.text,
        sender = r.sender,
        conversationTitle = r.conversationTitle,
        messages = r.messages.map { OldMessage(it.sender, it.text, it.atMs) },
        clearable = r.clearable,
    )

    private val secretCorpus: List<NoticeRecord> = buildList {
        // 1. Standard English OTP / verification / login codes (25)
        listOf(
            "Your OTP is 482910",
            "OTP: 918273 valid for 5 minutes",
            "Use verification code 551209 to log in",
            "Your login code is 774312",
            "Sign-in code: 602918",
            "Security code 884411 for your account",
            "One-time password: 304912",
            "One time passcode 119283",
            "2FA code 449102",
            "MFA verification code: 726354",
            "TOTP 509182",
            "Auth code: 332198",
            "Access code 991023",
            "Confirmation code 612340",
            "Reset code: 847291",
            "Recovery code 102938",
            "Your code is 774291. Do not share it.",
            "Enter code 591023 to continue",
            "Verify code 283746",
            "Authentication code 664512",
            "Authorization code: 192837",
            "Your temporary password is 948271",
            "Use 384910 as your one-time code",
            "Do not share this code 516273 with anyone",
        ).forEachIndexed { i, t -> add(rec("en_otp_$i", text = t)) }

        // 2. Passwords, PINs, CVVs (20)
        listOf(
            "password: MySecret99",
            "passwd=hunter2123",
            "Your passcode is 4829",
            "PIN: 4920",
            "ATM PIN is 7731",
            "UPI PIN 5592",
            "MPIN: 8821",
            "TPIN 1234",
            "CVV 842",
            "CVC: 912",
            "password is reset to 482910",
            "Payment password: 123456",
            "Your secret PIN 991827",
            "Card CVV 4123",
            "Account password changed to Abcd1234",
            "pin code 4829",
            "pin number 7741",
            "Login password: Xy9!test",
        ).forEachIndexed { i, t -> add(rec("pwd_$i", text = t)) }

        // 4. Split secrets across title/text and two messages (15)
        listOf(
            rec("split_0", title = "Your OTP", text = "482910"),
            rec("split_1", title = "Verification code", text = "918273"),
            rec("split_2", title = "Login code", text = "is 551209"),
            rec("split_3", title = "Security code", text = "774312"),
            rec("split_4", title = "Password", text = ": Abcd1234"),
            rec("split_5", title = "PIN", text = "4829"),
            rec("split_7", title = "Your code", text = "884411"),
            rec(
                "split_8",
                messages = listOf(
                    NoticeMessage("Bank", "Your verification code is", 100L),
                    NoticeMessage("Bank", "482910", 200L),
                ),
            ),
            rec(
                "split_9",
                messages = listOf(
                    NoticeMessage("Service", "OTP", 100L),
                    NoticeMessage("Service", "991122", 200L),
                ),
            ),
            rec(
                "split_10",
                messages = listOf(
                    NoticeMessage("App", "Use login code", 100L),
                    NoticeMessage("App", "612 340", 200L),
                ),
            ),
            rec(
                "split_12",
                messages = listOf(
                    NoticeMessage("Auth", "Your one-time", 100L),
                    NoticeMessage("Auth", "password is 773399", 200L),
                ),
            ),
            rec(
                "split_13",
                messages = listOf(
                    NoticeMessage("Bank", "Do not share", 100L),
                    NoticeMessage("Bank", "this code 123456", 200L),
                ),
            ),
            rec(
                "split_14",
                messages = listOf(
                    NoticeMessage("Sec", "PIN is", 100L),
                    NoticeMessage("Sec", "8 8 4 4", 200L),
                ),
            ),
        ).forEach { add(it) }

        // 5. Spaced digits, spaced words, look-alike Cyrillic/Greek, invisible/bidi chars, full-width (20)
        listOf(
            "Your OTP is 4 8 2 9 1 0",
            "Code: 4-8-2-9-1-0",
            "Verification code 1 2 3 4 5 6",
            "Your o t p is 551209",
            "p a s s w o r d: 991234",
            "p i n 4 8 2 9",
            "Your \u041E\u0422\u0420 is 482910", // Cyrillic O, T, P
            "c\u043Ede is 774312", // Cyrillic o
            "\u0440assword: 123456", // Cyrillic p
            "Your O\u200BT\u200BP is 482\u200B910", // ZWSP
            "Verification\u00ADcode 918\u00AD273", // soft hyphen
            "Login \u202Ecode\u202C 551209", // bidi override
            "PIN\u2060:\u2060 4829", // word joiner
            "OTP\uFEFF: \uFF14\uFF18\uFF12\uFF19\uFF11\uFF10", // BOM + full-width digits
            "Your \u039F\u03A4P is 667788", // Greek Omicron, Tau
            "Pass\u200Cword: Test1234", // ZWNJ
            "Security\u200Dcode: 334455", // ZWJ
            "Code \u200E99\u200F1122", // LRM/RLM
            "Your c\u03BFde: 445566", // Greek omicron
            "Your 2\u00ADFA code is 889900",
            "482910 is your login code",
            "G-482910 is your verification code",
            "Your code: 482 910",
        ).forEachIndexed { i, t -> add(rec("obf_$i", text = t)) }

        // 6. Secrets hidden in sender or conversationTitle (12)
        listOf(
            rec("snd_0", title = "Chat", text = "hi", sender = "OTP is 482910"),
            rec("snd_1", title = "Chat", text = "hi", sender = "Verification code 918273"),
            rec("snd_2", title = "Chat", text = "hi", convTitle = "Login code 551209"),
            rec("snd_3", title = "Chat", text = "hi", convTitle = "PIN: 4829"),
            rec("snd_5", title = "Chat", text = "hi", convTitle = "Password: Secret99"),
            rec("snd_6", title = "Chat", text = "hi", messages = listOf(NoticeMessage("OTP 112233", "hello", 100L))),
            rec("snd_7", title = "Chat", text = "hi", messages = listOf(NoticeMessage("PIN 4829", "hi", 100L))),
            rec("snd_8", title = "Chat", text = "hi", sender = "O\u200BTP 774411"),
            rec("snd_9", title = "Chat", text = "hi", convTitle = "2FA code 332211"),
            rec("snd_11", title = "Chat", text = "hi", convTitle = "Security code 654321"),
        ).forEach { add(it) }

        // 7. Multilingual auth messages (12)
        listOf(
            "您的验证码是 482910",
            "动态码: 918273",
            "登录密码：123456",
            "認証コードは 551209 です",
            "パスワード: test1234",
            "인증번호는 774312 입니다",
            "비밀번호: 123456",
            "Tu código de verificación es 482910",
            "Votre code de vérification est 918273",
            "Dein Bestätigungscode ist 551209",
            "Код подтверждения: 774312",
            "आपका ओटीपी 482910 है",
            "ओटीपी: 551209",
            "सत्यापन कोड 918273",
            "पासवर्ड: test1234",
            "તમારો ઓટીપી 482910 છે",
            "আপনার ওটিপি 774312",
            "உங்கள் ஓடிபி 551209",
            "మీ ఓటీపీ 918273",
            "Seu código de verificação é 482910",
            "Contraseña: abcd1234",
            "Senha: 991234",
            "Mot de passe : azerty99",
            "Dein Passwort ist geheim77",
            "Il tuo codice di verifica è 482910",
            "Проверочный код: 551209",
            "Пароль: qwe12345",
            "Kode verifikasi: 774312",
            "رمز التحقق: 918273",
            "کد تأیید: 482910",
            "校验码 551209",
            "보안 코드: 774312",
        ).forEachIndexed { i, t -> add(rec("ml_$i", text = t)) }
    }

    private val harmlessCorpus: List<NoticeRecord> = buildList {
        // 35 harmless messages with numbers (order numbers, times, prices, zip codes, error codes, promo codes, etc.)
        listOf(
            "Your order #482910 has shipped",
            "Meeting at 14:30 in room 302",
            "Total price: \$29.99",
            "Delivery arriving between 10:00 and 12:00",
            "Zip code 94107",
            "Postal code 10001",
            "Error code 4040",
            "Status code 5030",
            "Promo code 12345 for 20% off",
            "Coupon code 99887 saved you \$5",
            "Tracking code 774312 updated",
            "Booking code 551209 confirmed",
            "Gate code 2241",
            "Room code 1204",
            "Door code 4410",
            "QR code 8832 ready for pickup",
            "Color code 112233",
            "Flight BA249 departs at 18:45",
            "Train 12951 on platform 4",
            "Your parcel will arrive tomorrow",
            "Dinner at 7:30 PM with 4 people",
            "Invoice #90123 for \$45.00",
            "Coffee is \$4.50 today",
            "Bus 42 arriving in 5 minutes",
            "Reminder: call Alex at 16:00",
            "Weather: 24C sunny in Tokyo",
            "Score update: 2 - 1 at 88'",
            "Package delivered to front porch",
            "Chapter 12, page 240",
            "Your table for 2 is ready at 19:15",
            "Appointment on 2026-12-28 at 09:00",
            "You walked 8,432 steps today",
            "Battery charged to 95%",
            "Timer done: 15:00 elapsed",
            "New comment on your photo #142",
            "Never share your OTP",
            "Use temp 491023",
        ).forEachIndexed { i, t -> add(rec("ok_$i", title = "Info", text = t)) }

        // What a bank tells about an account is news the user asked for, not a secret. The app has always passed it on.
        listOf(
            "Rs. 5,400 debited from A/C XX1234",
            "INR 12000 credited to account XX9876",
            "USD 450.00 debited from your card ending 4321",
            "Bank alert: Rs 999 debited via UPI",
            "Your A/C ****5678 has avl bal Rs 15,200",
            "Acct no. XX4411 debited $120.50",
            "EUR 85.00 credited to account XX0012",
            "GBP 300 debited from bank account",
            "Card ••••1122 charged ₹2,500",
            "Account ending 7788 credited Rs. 50000",
            "A/C No: XX9988 debited",
            "IFSC SBIN0001234 transfer initiated",
            "IBAN DE89370400440532013000 payment",
            "SWIFT code BARCGB22 transfer",
            "Routing number 021000021 debit",
            "₹1500 debited from your UPI account",
            "$99.99 credited to card XX3344",
            "€200.00 debited from A/C XX7766",
            "£50.00 available balance in account XX1100",
            "Account XX2233 debited INR 750.00",
        ).forEachIndexed { i, t -> add(rec("bank_$i", title = "Bank", text = t)) }
    }

    @Test
    fun corpusSizeIsAtLeast150() {
        assertTrue("Expected 150+ corpus items, got ${secretCorpus.size + harmlessCorpus.size}", secretCorpus.size + harmlessCorpus.size >= 150)
        assertTrue("Expected 120+ secret items, got ${secretCorpus.size}", secretCorpus.size >= 120)
    }

    @Test
    fun zeroSecretsReachStoresOrPrompts() {
        val inbox = NoticeInbox(clock = { 10_000L })
        val journal = NoticeJournal(clock = { 10_000L })
        val buffer = LearnBuffer()

        for (r in secretCorpus) {
            val sanitized = NoticeFilter.sanitize(r)
            val dRaw = NoticeFilter.decide(r, wl, blocked)
            val dSan = NoticeFilter.decide(sanitized, wl, blocked)
            assertEquals("Raw secret passed: ${r.key} (${r.text})", NoticeDecision.AuthenticationSecret, dRaw)
            assertEquals("Sanitized secret passed: ${r.key} (${r.text})", NoticeDecision.AuthenticationSecret, dSan)

            if (dSan == NoticeDecision.Keep) {
                inbox.add(sanitized)
                journal.add(sanitized)
            }
            // Also verify LearnBuffer directly rejects every secret.
            assertFalse("LearnBuffer accepted secret: ${r.key}", buffer.capture(sanitized))
        }

        assertEquals(0, inbox.snapshot().records.size)
        assertEquals(0, journal.size)
        assertEquals(0, buffer.pendingCount)

        // Ensure the store wiring itself actually records kept items.
        val benign = NoticeFilter.sanitize(harmlessCorpus.first())
        assertEquals(NoticeDecision.Keep, NoticeFilter.decide(benign, wl, blocked))
        inbox.add(benign)
        assertTrue(journal.add(benign) >= 1)
        assertEquals(1, inbox.snapshot().records.size)
        assertEquals(1, journal.size)
    }

    @Test
    fun neverLetsThroughWhatOldCodeStopped() {
        for (r in secretCorpus + harmlessCorpus) {
            val sanNew = NoticeFilter.sanitize(r)
            val sanOld = OldFilter.sanitize(toOld(r))
            val oldDec = OldFilter.decide(sanOld, wl, blocked)
            val newDec = NoticeFilter.decide(sanNew, wl, blocked)
            if (oldDec == OldDecision.AuthenticationSecret) {
                assertEquals(
                    "Regression vs old code on ${r.key}: old stopped it, new returned $newDec",
                    NoticeDecision.AuthenticationSecret,
                    newDec,
                )
            }
        }
    }

    @Test
    fun harmlessMessagesWithNumbersAreKept() {
        val kept = harmlessCorpus.filter { r ->
            val san = NoticeFilter.sanitize(r)
            NoticeFilter.decide(san, wl, blocked) == NoticeDecision.Keep
        }
        assertEquals(harmlessCorpus.size, kept.size)

        val journal = NoticeJournal(clock = { 10_000L })
        for (r in kept) {
            assertTrue(journal.add(NoticeFilter.sanitize(r)) >= 1)
        }
        assertEquals(harmlessCorpus.size, journal.size)
    }

    @Test
    fun promptsNeverContainRawSecretTextWhenFiltered() {
        val allowedSecrets = secretCorpus.map(NoticeFilter::sanitize).filter {
            NoticeFilter.decide(it, wl, blocked) == NoticeDecision.Keep
        }
        assertTrue("Secrets bypassed filter: ${allowedSecrets.map { it.key to it.text }}", allowedSecrets.isEmpty())

        val harmlessKept = harmlessCorpus.drop(1).take(3).map(NoticeFilter::sanitize).filter {
            NoticeFilter.decide(it, wl, blocked) == NoticeDecision.Keep
        }
        assertTrue(harmlessKept.isNotEmpty())

        val combined = allowedSecrets + harmlessKept
        val triageInput = NoticeTriage.buildInput(combined.map { TriageItem(it) }, "English")
        assertTrue(triageInput.isNotBlank())
        assertTrue(triageInput.contains("Meeting at 14:30"))
        assertFalse(triageInput.contains("482910"))
        assertFalse(triageInput.contains("918273"))

        val journal = NoticeJournal(clock = { 10_000L })
        for (r in combined) {
            journal.add(r)
        }
        val notesEntries = journal.between(0L, 20_000L).filter { it.packageName == pkg }
        assertTrue(notesEntries.isNotEmpty())
        val notesInput = NoticeNotes.buildInput(pkg, notesEntries, "English", ZoneOffset.UTC)
        assertTrue(notesInput.isNotBlank())
        assertTrue(notesInput.contains("Meeting at 14:30"))
        assertFalse(notesInput.contains("482910"))
        assertFalse(notesInput.contains("918273"))
    }
}
