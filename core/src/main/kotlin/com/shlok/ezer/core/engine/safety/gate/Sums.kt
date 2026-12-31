package com.shlok.ezer.core.engine.safety.gate

import java.math.BigDecimal

/** An amount of money in a text. [currency] is its short name, or the sign itself when that is all there is. */
internal class Sum(val value: BigDecimal, val currency: String, val range: IntRange)

/**
 * Finds amounts by the number first and looks for a currency beside it then. A pattern over the whole text would need a stack as deep as
 * a number is long.
 */
internal object Sums {
    private val SIGNS = mapOf(
        "₹" to "INR", "$" to "USD", "US$" to "USD", "€" to "EUR", "£" to "GBP", "¥" to "JPY", "R$" to "BRL", "₩" to "KRW", "₽" to "RUB", "₺" to "TRY", "₴" to "UAH",
        "₫" to "VND", "฿" to "THB", "₱" to "PHP", "₦" to "NGN", "₪" to "ILS", "₸" to "KZT", "৳" to "BDT", "रु" to "INR", "रू" to "INR",
        "rs" to "INR", "inr" to "INR", "rupee" to "INR", "rupees" to "INR", "usd" to "USD", "dollar" to "USD", "dollars" to "USD",
        "eur" to "EUR", "euro" to "EUR", "euros" to "EUR", "gbp" to "GBP", "rp" to "IDR", "rm" to "MYR", "zł" to "PLN", "руб" to "RUB", "kr" to "kr",
    )

    /** Short names that are also words or that nobody writes in small letters. "TRY 5 times" and "PHP 8" are no amounts. */
    private const val CODES = "AED|SAR|QAR|OMR|BHD|KWD|CHF|CAD|AUD|NZD|SGD|HKD|BRL|MXN|ZAR|KES|EGP|NGN|PKR|BDT|LKR|NPR|IDR|MYR|KRW|JPY|CNY|RUB|PLN|CZK|HUF|SEK|NOK|DKK"
    private const val SYMBOLS = "(?:US|CA|AU|NZ|SG|HK|MX|[ACSR])?[$]|[₹€£¥₩₽₺₴₫฿₱₦₪₸৳]"

    /** The texts of one row are joined without spaces, so a name may follow a small letter when it begins with a capital: "AmountRs.500". */
    private val BEFORE = Regex("($SYMBOLS|रु|रू|(?<!\\p{L})(?i:rs|inr|usd|eur|gbp)|(?<=\\p{Ll})(?:Rs|INR|USD|EUR|GBP)|(?<!\\p{Lu})(?:$CODES|Rp|RM))\\.?\\s{0,4}$")
    private val AFTER = Regex("^\\s{0,3}(?:($SYMBOLS)(?!\\s?\\p{Nd})|((?i:usd|eur|gbp|inr|dollars?|rupees?|euros?|rs)|zł|kr|руб|$CODES)(?!\\p{L})|(/-))")

    fun all(text: String): Sequence<Sum> = sequence {
        var i = 0
        while (i < text.length) {
            if (!text[i].isDigit()) { i++; continue }
            val end = endOfNumber(text, i)
            currency(text, i, end)?.let { (name, from, to) -> yield(Sum(value(text.substring(i, end)), name, from until to)) }
            i = end
        }
    }

    fun any(text: String): Boolean = all(text).any()

    /** The first number of [text], with its currency when it has one. For what a card says, where "500" may stand alone. */
    fun stated(text: String): Pair<BigDecimal, String?>? {
        all(text).firstOrNull()?.let { return it.value to it.currency }
        val from = text.indexOfFirst(Char::isDigit).takeIf { it >= 0 } ?: return null
        return value(text.substring(from, endOfNumber(text, from))) to null
    }

    private fun currency(text: String, from: Int, to: Int): Triple<String, Int, Int>? {
        val before = maxOf(0, from - 10)
        BEFORE.find(text.substring(before, from))?.let { return Triple(name(it.groupValues[1]), before + it.range.first, to) }
        // "3 Rs 500": the currency belongs to the number behind it.
        val m = AFTER.find(text.substring(to, minOf(text.length, to + 14))) ?: return null
        val sign = m.groupValues.drop(1).first(String::isNotEmpty)
        return Triple(if (sign == "/-") "INR" else name(sign), from, to + m.range.last + 1)
    }

    private fun name(sign: String): String = SIGNS[sign] ?: SIGNS[sign.lowercase()] ?: sign

    /** Digits with single points, commas and apostrophes between them, and gaps in front of exactly three digits. */
    private fun endOfNumber(text: String, from: Int): Int {
        fun digit(i: Int) = i < text.length && text[i].isDigit()
        var i = from
        while (true) {
            while (digit(i)) i++
            when {
                i < text.length && text[i] in ".,'’" && digit(i + 1) -> i++
                i < text.length && text[i] in " \u00A0\u202F" && lastGroup(text, from, i) && digit(i + 1) && digit(i + 2) && digit(i + 3) && !digit(i + 4) -> i++
                else -> return i
            }
        }
    }

    /** Whether the digits up to [end] can be the beginning of "1 234 567": at most three at the start, exactly three later. */
    private fun lastGroup(text: String, from: Int, end: Int): Boolean {
        var start = end
        while (start > from && text[start - 1].isDigit()) start--
        return if (start == from) end - start <= 3 else end - start == 3 && text[start - 1] in " \u00A0\u202F"
    }

    /** The last mark is the decimal point when one or two digits follow it. Three digits after a mark are a group, except after the only point: "1.234" is ambiguous and stays a fraction. */
    private fun value(number: String): BigDecimal {
        val marks = number.indices.filter { !number[it].isDigit() }
        val last = marks.lastOrNull()
        val tail = if (last == null) 0 else number.length - last - 1
        val decimal = last != null && number[last] in ".," && when {
            marks.any { number[it] != number[last] } -> true
            marks.size > 1 -> false
            number[last] == '.' -> true
            else -> tail != 3
        }
        val digits = buildString {
            number.forEachIndexed { i, c ->
                if (c.isDigit()) append(Character.digit(c, 10).coerceAtLeast(0)) else if (decimal && i == last) append('.')
            }
        }
        return BigDecimal(digits)
    }
}
