package com.shlok.ezer.core.engine.trigger

private val CALL_NUMBER = Regex("\\+?[0-9]{7,15}")
private val NUMBER_PUNCTUATION = Regex("[ ().-]")

/** [value] as digits with an optional `+`, or null when it is no full phone number. Emergency and service codes are none. */
fun normalizedCallNumber(value: String): String? = value.trim().replace(NUMBER_PUNCTUATION, "").takeIf(CALL_NUMBER::matches)
