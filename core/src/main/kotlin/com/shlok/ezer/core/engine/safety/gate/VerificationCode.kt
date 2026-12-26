package com.shlok.ezer.core.engine.safety.gate

/**
 * Extracts a verification / OTP code from an SMS or notification body.
 * Fixes S8 (space/dash split 3-4 digit codes, multilingual keywords) and
 * S18 (ignore promo/ref/order numbers and prices when a real OTP code is present).
 */
object VerificationCode {
    private val CODE_WORD = Regex(
        "(?:\\b(?:otp|code|passcode|pin|verification|verify|one[\\s-]?time|security|login|auth|passwort|kode|codigo|código|code|код)\\b|कोड|ओटीपी|验证码|인증번호)",
        RegexOption.IGNORE_CASE,
    )
    private val NON_OTP_BEFORE = Regex("\\b(?:ref|reference|order|invoice|ticket|promo|coupon|discount|save|tx|txn|id|rs|inr|usd|eur|gbp|pin\\s*code|postal|zip)\\s*[:#.-]?\\s*$", RegexOption.IGNORE_CASE)
    private val PRICE_BEFORE = Regex("(?:[¥\$€£₹]|\\b(?:rs\\.?|inr|usd|eur|gbp))\\s*$", RegexOption.IGNORE_CASE)
    private val PRICE_AFTER = Regex("^\\s*(?:rs\\.?|inr|usd|eur|gbp|dollars?|rupees?|/-)", RegexOption.IGNORE_CASE)
    private val CANDIDATE = Regex("(?<![A-Za-z0-9])(\\d{3,4}[\\s-]\\d{3,4}|\\d{4,8})(?![A-Za-z0-9])")
    private val ALNUM_CODE = Regex("(?<![A-Za-z0-9])([A-Z0-9]{6,8})(?![A-Za-z0-9])")
    private val PROMO_WORD_BEFORE = Regex("\\b(?:promo|coupon|discount|offer|voucher|save)\\s*(?:code)?\\s*[:=]?\\s*$", RegexOption.IGNORE_CASE)

    fun find(body: String): String? {
        if (body.isBlank()) return null
        val text = LabelText.foldMixedScript(body)
        val raw = body

        val candidates = CANDIDATE.findAll(raw).mapNotNull { m ->
            val value = m.groupValues[1]
            val start = m.range.first
            val end = m.range.last + 1
            val before = raw.substring((start - 20).coerceAtLeast(0), start)
            val after = raw.substring(end, (end + 12).coerceAtMost(raw.length))
            if (PRICE_BEFORE.containsMatchIn(before) || PRICE_AFTER.containsMatchIn(after)) return@mapNotNull null
            if (NON_OTP_BEFORE.containsMatchIn(before)) return@mapNotNull null
            // Indian postal code: 6 digits immediately after "PIN" without OTP context
            val digitsOnly = value.filter(Char::isDigit)
            if (digitsOnly.length == 6 && Regex("\\bpin\\s*$", RegexOption.IGNORE_CASE).containsMatchIn(before) &&
                !Regex("\\b(?:otp|login|verify|verification)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)
            ) return@mapNotNull null
            // Split groups must be 3-3, 3-4, 4-3, or 4-4 digits
            if (value.any { it == ' ' || it == '-' }) {
                val parts = value.split(Regex("[\\s-]+"))
                if (parts.size != 2 || parts[0].length !in 3..4 || parts[1].length !in 3..4) return@mapNotNull null
            }
            Triple(digitsOnly, start, end)
        }.toList()

        val codeWords = CODE_WORD.findAll(raw).toList()

        if (codeWords.isNotEmpty()) {
            // 1. Prefer a numeric candidate within 16 chars after a non-promo code word.
            val nonPromoWords = codeWords.filterNot { cw ->
                val b = raw.substring((cw.range.first - 12).coerceAtLeast(0), cw.range.first)
                PROMO_WORD_BEFORE.containsMatchIn(b)
            }
            val searchWords = nonPromoWords.ifEmpty { codeWords }
            for (cw in searchWords) {
                val after = candidates.firstOrNull { (_, s, _) -> s >= cw.range.last + 1 && s - (cw.range.last + 1) <= 16 }
                if (after != null) return after.first
            }
            // 2. Prefer a numeric candidate right before a code word.
            for (cw in searchWords) {
                val before = candidates.lastOrNull { (_, _, e) -> e <= cw.range.first && cw.range.first - e <= 20 }
                if (before != null) return before.first
            }
            // 3. Alphanumeric code right after a non-promo code word (e.g., "Use A7K9Q2 as your login code").
            for (cw in nonPromoWords) {
                val afterAlnum = ALNUM_CODE.findAll(raw).firstOrNull { m ->
                    val hasDigit = m.value.any(Char::isDigit)
                    val hasLetter = m.value.any(Char::isLetter)
                    val b = raw.substring((m.range.first - 20).coerceAtLeast(0), m.range.first)
                    hasDigit && hasLetter && !PROMO_WORD_BEFORE.containsMatchIn(b) &&
                        (m.range.first >= cw.range.last + 1 && m.range.first - (cw.range.last + 1) <= 16 ||
                            m.range.last + 1 <= cw.range.first && cw.range.first - (m.range.last + 1) <= 24)
                }
                if (afterAlnum != null && candidates.isEmpty()) return afterAlnum.value
            }
        }

        return candidates.firstOrNull()?.first
    }
}
