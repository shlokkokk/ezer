package com.shlok.ezer.core.engine.trigger

private val CALL_NUMBER = Regex("\\+?[0-9]{7,15}")
private val NUMBER_PUNCTUATION = Regex("[ ().-]")

/** [value] as digits with an optional `+`, or null when it is no full phone number. Emergency and service codes are none. */
fun normalizedCallNumber(value: String): String? = value.trim().replace(NUMBER_PUNCTUATION, "").takeIf(CALL_NUMBER::matches)

/** The numbers a plan may call without asking, kept in one text with [CALL_NUMBER_LIST] between them. */
fun callNumbers(value: String): List<String> = value.split(CALL_NUMBER_LIST).mapNotNull(::normalizedCallNumber).distinct()

/** [value] with every number in its kept form, or null when it is empty or one of them is no phone number. */
fun normalizedCallNumbers(value: String): String? {
    val parts = value.split(CALL_NUMBER_LIST).filter { it.isNotBlank() }
    val numbers = parts.mapNotNull(::normalizedCallNumber)
    return numbers.distinct().joinToString(CALL_NUMBER_LIST).takeIf { numbers.isNotEmpty() && numbers.size == parts.size }
}

const val CALL_NUMBER_LIST = ";"
