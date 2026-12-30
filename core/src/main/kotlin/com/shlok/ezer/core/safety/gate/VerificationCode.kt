package com.shlok.ezer.core.safety.gate

object VerificationCode {
    private const val SURE_WORDS = "verification code|security code|confirmation code|login code|one-time code|one-time password|passcode|OTP"
    private const val WORDS = "$SURE_WORDS|code"
    /** Not the end of "SAVE2025", nor a number that says what else it is, as in "Ref 99887766" or "card ending 1234". */
    private const val OWN_NUMBER = "(?<![A-Za-z])(?<!(?:ref|reference|order|account|a/c|acct|card|ending|ticket|booking|invoice|transaction|txn|call|promo code|coupon code)(?: ?(?:no|id|number|in|with))?[.:#]{0,2} ?)${CodeNumbers.CODE}"
    private const val WORDS_THEN_CODE = "(?:$WORDS)[^0-9]{0,12}?${CodeNumbers.CODE}"
    private const val CODE_THEN_WORDS = "${CodeNumbers.CODE}[^0-9]{0,12}?(?:$WORDS)"
    private val keyword = Regex("(?:$WORDS)", RegexOption.IGNORE_CASE)
    private val after = Regex(WORDS_THEN_CODE, RegexOption.IGNORE_CASE)
    private val before = Regex(CODE_THEN_WORDS, RegexOption.IGNORE_CASE)
    private val number = Regex(CodeNumbers.CODE, RegexOption.IGNORE_CASE)

    /** The code without the space or dash that some services write into it. */
    fun find(body: String): String? = number(body)?.filter(Char::isDigit)

    private val ownNumber = Regex(OWN_NUMBER, RegexOption.IGNORE_CASE)
    private val besides = listOf(SURE_WORDS, WORDS).associateWith { words ->
        listOf(Regex("(?:$words)[^0-9]{0,12}?$OWN_NUMBER", RegexOption.IGNORE_CASE), Regex("$OWN_NUMBER[^0-9]{0,12}?(?:$words)", RegexOption.IGNORE_CASE))
    }

    private fun near(words: String, body: String): String? = besides.getValue(words).firstNotNullOfOrNull { it.find(body)?.groupValues?.get(1) }

    private fun number(body: String): String? {
        if (!keyword.containsMatchIn(body)) return null
        for (words in listOf(SURE_WORDS, WORDS)) near(words, body)?.let { return it }
        ownNumber.find(body)?.let { return it.groupValues[1] }
        after.find(body)?.let { return it.groupValues[1] }
        before.find(body)?.let { return it.groupValues[1] }
        return number.find(body)?.groupValues?.get(1)
    }
}
