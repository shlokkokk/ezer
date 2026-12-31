package com.shlok.ezer.core.safety.gate

/** How amounts are written on screens, shared by everything that has to notice one. */
internal object MoneyText {
    /**
     * A currency named before the number: "Rs. 500", "INR 500". After a lower-case letter it has to start with a capital,
     * because the texts of one row are joined without spaces ("AmountRs.500") while "hours 5" is no amount.
     */
    private const val CODE_BEFORE = "(?:(?<!\\p{L})(?i:rs\\.?|inr|usd|eur|gbp)|(?<=\\p{Ll})(?:Rs\\.?|INR|USD|EUR|GBP))"
    const val BEFORE = "(?:[¥$€£₹]|$CODE_BEFORE)"

    /** Takes out the commas inside a number, in thousands (1,234,567) and in lakhs and crores (12,34,567). A loop, because a pattern runs out of stack on thousands of commas. */
    fun withoutGrouping(text: String): String {
        if (',' !in text) return text
        fun digit(i: Int) = text.getOrNull(i)?.isAsciiDigit() == true
        // From the right: whether whole groups follow from here up to the end of a number.
        val grouped = BooleanArray(text.length + 1)
        for (i in text.length - 1 downTo 0) {
            if (!digit(i) || !digit(i + 1)) continue
            grouped[i] = digit(i + 2) && !digit(i + 3) ||
                text.getOrNull(i + 2) == ',' && grouped[i + 3] || digit(i + 2) && text.getOrNull(i + 3) == ',' && grouped[i + 4]
        }
        return buildString(text.length) { text.forEachIndexed { i, c -> if (c != ',' || !digit(i - 1) || !grouped[i + 1]) append(c) } }
    }

    private val CURRENCIES = listOf(
        "INR" to Regex("₹|(?<!\\p{L})(?i:rs|inr|rupees?)(?!\\p{L})|(?<=\\p{Ll})(?:Rs|INR)(?!\\p{L})"),
        "USD" to Regex("\\$|(?<!\\p{L})(?i:usd|dollars?)(?!\\p{L})|(?<=\\p{Ll})USD(?!\\p{L})"),
        "EUR" to Regex("€|(?<!\\p{L})(?i:eur|euros?)(?!\\p{L})|(?<=\\p{Ll})EUR(?!\\p{L})"),
        "GBP" to Regex("£|(?<!\\p{L})(?i:gbp|pounds?)(?!\\p{L})|(?<=\\p{Ll})GBP(?!\\p{L})"),
        "JPY" to Regex("¥"),
    )

    /** The currency named in [text], null when it names none. */
    fun currency(text: String): String? = CURRENCIES.firstOrNull { it.second.containsMatchIn(text) }?.first

    private fun Char.isAsciiDigit() = this in '0'..'9'
}
