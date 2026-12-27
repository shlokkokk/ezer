package com.shlok.ezer.core.safety.gate

object VerificationCode {
    private const val SURE_WORDS = "verification code|security code|confirmation code|login code|one-time code|one-time password|passcode|OTP"
    private const val WORDS = "$SURE_WORDS|code"
    /** Never the price in "OTP for Rs. 1500 is 482913", nor a part of "Rs. 1,500". */
    private const val NUMBER = "(?<![0-9])(?<!(?:Rs\\.?|INR|USD|EUR|GBP|[¥$€£₹]) ?)(?<![0-9],)(?<![0-9][ -]{1,3})([0-9]{3}[ -][0-9]{3}|[0-9]{4}[ -][0-9]{4}|[0-9]{4,8})(?![0-9])(?![ -]{1,3}[0-9])"
    /** Not the end of "SAVE2025", nor a number that says what else it is, as in "Ref 99887766" or "card ending 1234". */
    private const val OWN_NUMBER = "(?<![A-Za-z])(?<!(?:ref|reference|order|account|a/c|acct|card|ending|ticket|booking|invoice|transaction|txn|call|promo code|coupon code)(?: ?(?:no|id|number|in|with))?[.:#]{0,2} ?)$NUMBER"
    private val keyword = Regex("(?:$WORDS)", RegexOption.IGNORE_CASE)
    private val after = Regex("(?:$WORDS)[^0-9]{0,12}?$NUMBER", RegexOption.IGNORE_CASE)
    private val before = Regex("$NUMBER[^0-9]{0,12}?(?:$WORDS)", RegexOption.IGNORE_CASE)
    private val number = Regex(NUMBER, RegexOption.IGNORE_CASE)

    /** The code without the space or dash that some services write into it. */
    fun find(body: String): String? = number(body)?.filter(Char::isDigit)

    private val ownNumber = Regex(OWN_NUMBER, RegexOption.IGNORE_CASE)
    private val besides = listOf(SURE_WORDS, WORDS).associateWith { words ->
        listOf(Regex("(?:$words)[^0-9]{0,12}?$OWN_NUMBER", RegexOption.IGNORE_CASE), Regex("$OWN_NUMBER[^0-9]{0,12}?(?:$words)", RegexOption.IGNORE_CASE))
    }

    private val PRICE = Regex("(?:Rs\\.?|INR|USD|EUR|GBP|[¥$€£₹])\\s?$", RegexOption.IGNORE_CASE)
    private fun notPrice(body: String, match: MatchResult): Boolean {
        val g = match.groups[1] ?: return false
        return !PRICE.containsMatchIn(body.substring((g.range.first - 10).coerceAtLeast(0), g.range.first))
    }

    private fun near(words: String, body: String): String? = besides.getValue(words).firstNotNullOfOrNull { rx ->
        rx.findAll(body).firstOrNull { notPrice(body, it) }?.groupValues?.get(1)
    }

    private fun number(body: String): String? {
        if (!keyword.containsMatchIn(body)) return null
        for (words in listOf(SURE_WORDS, WORDS)) near(words, body)?.let { return it }
        ownNumber.findAll(body).firstOrNull { notPrice(body, it) }?.let { return it.groupValues[1] }
        after.findAll(body).firstOrNull { notPrice(body, it) }?.let { return it.groupValues[1] }
        before.findAll(body).firstOrNull { notPrice(body, it) }?.let { return it.groupValues[1] }
        return number.findAll(body).firstOrNull { notPrice(body, it) }?.groupValues?.get(1)
    }
}
