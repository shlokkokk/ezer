package com.shlok.ezer.core.engine.safety.gate

import com.shlok.ezer.core.safety.gate.CodeNumbers

/** The login code in a message, in plain digits and without the gap some services write into it. */
object VerificationCode {
    private const val SURE = "verification code|security code|confirmation code|login code|one-time code|one-time password|passcode|OTP|" +
        "código de verificación|código de verificação|code de vérification|codice di verifica|код подтверждения|ओटीपी|ઓટીપી|ওটিপি|ஓடிபி|验证码|驗證碼|認証コード|인증번호|인증 번호|رمز التحقق"
    private const val ANY = "$SURE|code|código|codice|(?<!\\p{L})(?:kod|код|кода)(?!\\p{L})|कोड|કોડ|কোড|குறியீடு|コード|코드|رمز|รหัส"
    private const val NEAR = 12

    /** "Ref 99887766", "card ending 1234": the number says what else it is. */
    private val NAMED = Regex(
        "(?:ref|reference|order|account|a/c|acct|card|ending|ticket|booking|invoice|transaction|txn|call|promo code|coupon code)(?: ?(?:no|id|number|in|with))?[.:#]{0,2} ?$", RegexOption.IGNORE_CASE,
    )
    private val NUMBER = Regex(CodeNumbers.CODE, RegexOption.IGNORE_CASE)
    private val WORDS = listOf(SURE, ANY).map { Regex(it, RegexOption.IGNORE_CASE) }

    fun find(body: String): String? {
        val words = WORDS.map { w -> w.findAll(body).map { it.range }.toList() }
        if (words.last().isEmpty()) return null
        val numbers = NUMBER.findAll(body).map { it.groups[1]!!.range }.toList()
        // The end of "SAVE2025" is no number of its own either.
        val own = numbers.filterNot { n -> body.getOrNull(n.first - 1).let { it != null && (it in 'a'..'z' || it in 'A'..'Z') } || NAMED.containsMatchIn(body.substring(maxOf(0, n.first - 40), n.first)) }

        fun near(from: Int, to: Int) = to - from in 0..NEAR && (from until to).none { body[it] in '0'..'9' }
        fun beside(numbers: List<IntRange>, words: List<IntRange>) =
            numbers.firstOrNull { n -> words.any { near(it.last + 1, n.first) } } ?: numbers.firstOrNull { n -> words.any { near(n.last + 1, it.first) } }

        val code = words.firstNotNullOfOrNull { beside(own, it) } ?: own.firstOrNull() ?: beside(numbers, words.last()) ?: numbers.firstOrNull() ?: return null
        return body.substring(code).filter(Char::isDigit).map { Character.digit(it, 10) }.joinToString("")
    }
}
