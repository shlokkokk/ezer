package com.shlok.ezer.core.safety.gate

object VerificationCode {
    private const val WORDS = "verification code|security code|confirmation code|login code|one-time code|one-time password|passcode|code|OTP"
    /** Never the price in "OTP for Rs. 1500 is 482913", nor a part of "Rs. 1,500". */
    private const val NUMBER = "(?<![0-9])(?<!(?:Rs\\.?|INR|USD|EUR|GBP|[¥$€£₹]) ?)(?<![0-9],)((?<![0-9][ -])[0-9]{3,4}[ -][0-9]{3,4}(?![ -]?[0-9])|[0-9]{4,8})(?![0-9])"
    private val keyword = Regex("(?:$WORDS)", RegexOption.IGNORE_CASE)
    private val after = Regex("(?:$WORDS)[^0-9]{0,12}?$NUMBER", RegexOption.IGNORE_CASE)
    private val before = Regex("$NUMBER[^0-9]{0,12}?(?:$WORDS)", RegexOption.IGNORE_CASE)
    private val number = Regex(NUMBER, RegexOption.IGNORE_CASE)

    /** The code without the space or dash that some services write into it. */
    fun find(body: String): String? = number(body)?.filter(Char::isDigit)

    private fun number(body: String): String? {
        if (!keyword.containsMatchIn(body)) return null
        after.find(body)?.let { return it.groupValues[1] }
        before.find(body)?.let { return it.groupValues[1] }
        return number.find(body)?.groupValues?.get(1)
    }
}
