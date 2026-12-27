package com.shlok.ezer.core.engine.proactive

import com.shlok.ezer.core.engine.memory.SensitiveFilter
import java.text.Normalizer

internal object LearnText {
    private val INVISIBLE_AND_BIDI = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2069\\u00AD\\u061C\\u180E\\uFEFF]")
    private val WHITESPACE = Regex("\\s+")
    private val CONFUSABLES = mapOf(
        '\u0410' to 'A', '\u0430' to 'a',
        '\u0412' to 'B', '\u0432' to 'b',
        '\u0415' to 'E', '\u0435' to 'e',
        '\u041A' to 'K', '\u043A' to 'k',
        '\u041C' to 'M', '\u043C' to 'm',
        '\u041D' to 'H', '\u043D' to 'h',
        '\u041E' to 'O', '\u043E' to 'o',
        '\u0420' to 'P', '\u0440' to 'p',
        '\u0421' to 'C', '\u0441' to 'c',
        '\u0422' to 'T', '\u0442' to 't',
        '\u0425' to 'X', '\u0445' to 'x',
        '\u0423' to 'Y', '\u0443' to 'y',
        '\u0456' to 'i', '\u0406' to 'I',
        '\u0458' to 'j', '\u0408' to 'J',
        '\u0455' to 's', '\u0405' to 'S',
        '\u039F' to 'O', '\u03BF' to 'o',
        '\u0391' to 'A', '\u03B1' to 'a',
        '\u0395' to 'E', '\u03B5' to 'e',
        '\u0399' to 'I', '\u039A' to 'K',
        '\u039C' to 'M', '\u039D' to 'N',
        '\u03A1' to 'P', '\u03A4' to 'T',
        '\u03A7' to 'X', '\u0396' to 'Z',
    )

    private val SPACED_DIGITS = Regex("(?<=[0-9])[\\s\\-_.](?=[0-9])")
    private val DIGIT_SEQ = Regex("(?<![0-9A-Za-z])[0-9]{4,8}(?![0-9A-Za-z])")
    private val CVV_CODE = Regex("(?<![A-Za-z])(?:cvv|cvc)(?![A-Za-z])[\\s:=]*(?:is\\s+|was\\s+)?[0-9]{3,4}(?![0-9])", RegexOption.IGNORE_CASE)
    private val AUTH_KEYWORDS = Regex(
        "(?<![A-Za-z])(" +
            "otp|one[\\s\\-]*time[\\s\\-]*(?:password|passcode|pin|code)|" +
            "verification[\\s\\-]*code|verify[\\s\\-]*code|" +
            "security[\\s\\-]*code|login[\\s\\-]*code|log[\\s\\-]*in[\\s\\-]*code|" +
            "sign[\\s\\-]*in[\\s\\-]*code|signin[\\s\\-]*code|" +
            "auth(?:entication|orization)?[\\s\\-]*code|" +
            "access[\\s\\-]*code|confirm(?:ation)?[\\s\\-]*code|" +
            "reset[\\s\\-]*code|recovery[\\s\\-]*code|" +
            "passcode|pass[\\s\\-]*word|passwd|pin[\\s\\-]*(?:code|number)?|" +
            "2fa|mfa|totp|cvv|cvc|mpin|tpin|upi[\\s\\-]*pin|atm[\\s\\-]*pin|" +
            "do\\s+not\\s+share|never\\s+share|" +
            "bank\\s+alert|debit(?:ed)?|credit(?:ed)?|account\\s+(?:no|number|xx|ended|ending)|" +
            "a/c\\s*(?:no|xx|\\*)|ifsc|iban|swift\\s+code|routing\\s+(?:no|number)" +
            ")(?![A-Za-z])",
        RegexOption.IGNORE_CASE,
    )

    private val MULTILINGUAL_AUTH = Regex(
        "验证码|校验码|动态码|口令|密码|安全码|登录码|确认码|" +
            "認証コード|確認コード|パスワード|ワンタイム|" +
            "인증번호|비밀번호|보안코드|" +
            "código\\s+de\\s+(?:verificación|seguridad|acceso)|contraseña|" +
            "code\\s+de\\s+(?:vérification|sécurité|connexion)|mot\\s+de\\s+passe|" +
            "bestätigungscode|sicherheitscode|passwort|einmalpasswort|" +
            "codice\\s+di\\s+(?:verifica|sicurezza)|" +
            "код\\s+(?:подтверждения|безопасности|входа)|пароль|" +
            "ओटीपी|पासवर्ड|सत्यापन\\s+कोड",
        RegexOption.IGNORE_CASE,
    )

    private val NOT_AUTH_PREFIX = Regex(
        "(?:zip|postal|post|area|country|dial|error|err|http|status|promo|promotional|" +
            "coupon|discount|offer|voucher|tracking|track|booking|reservation|order|" +
            "invoice|receipt|ref|reference|qr|bar|color|colour|hex|rgb|room|gate|door|" +
            "seat|flight|train|bus|platform|locker|parcel|delivery|table|booth|exit|" +
            "product|item|sku|model|serial|part|style|size|dress|course|class|subject|" +
            "branch|store|shop|channel|episode|version|build|issue|ticket|case|claim|" +
            "policy|license|licence|permit|port|pin\\s+drop|dropped\\s+pin|map\\s+pin)\\s+code",
        RegexOption.IGNORE_CASE,
    )

    private val GENERIC_CODE = Regex("(?<![A-Za-z])code(?![A-Za-z])", RegexOption.IGNORE_CASE)
    private val SPLIT_DIGITS = Regex("(?:^|\\D)([0-9](?:[\\s\\-]+[0-9]){3,7})(?:\\D|$)")
    private val BANK_MONEY_PIN = Regex(
        "(?:rs\\.?|inr|usd|eur|gbp|\\$|€|£|₹)\\s*[0-9][0-9,.]*.*(?:a/c|account|card|bank|debited|credited|upi|avl\\s*bal|available\\s*bal)",
        RegexOption.IGNORE_CASE,
    )
    private val BANK_ALERT_REV = Regex(
        "(?:a/c|account|card|bank|debited|credited|upi|avl\\s*bal|available\\s*bal).*(?:rs\\.?|inr|usd|eur|gbp|\\$|€|£|₹)\\s*[0-9][0-9,.]*",
        RegexOption.IGNORE_CASE,
    )
    private val BANK_MASKED_ACCOUNT = Regex(
        "(?:a/c|account|acct|card)\\s*(?:no\\.?|number|#)?\\s*[:\\-]?\\s*(?:x{2,}|\\*{2,}|•{2,})\\s*[0-9]{2,6}",
        RegexOption.IGNORE_CASE,
    )
    private val BANK_ROUTING_ID = Regex(
        "(?<![A-Za-z])(?:ifsc\\s+[A-Z0-9]{6,15}|iban\\s+[A-Z0-9]{10,34}|swift\\s*code\\s+[A-Z0-9]{6,11}|routing\\s*(?:no\\.?|number)\\s*[0-9]{6,12})(?![A-Za-z0-9])",
        RegexOption.IGNORE_CASE,
    )
    private val UNLABELED_PIN_PHRASE = Regex(
        "(?<![A-Za-z])(?:your|the|use|enter|is|:)\\s+(?:secret|temp|temporary|one[\\s\\-]?time)\\s+[0-9]{4,8}(?![0-9])",
        RegexOption.IGNORE_CASE,
    )
    private val SPACED_WORD_CODE = Regex(
        "(?<![A-Za-z])(?:o\\s*t\\s*p|p\\s*i\\s*n|p\\s*a\\s*s\\s*s\\s*w\\s*o\\s*r\\s*d|c\\s+o\\s*d\\s*e|c\\s*v\\s*v)(?![A-Za-z])",
        RegexOption.IGNORE_CASE,
    )

    private const val BRIEF_MAX = 120
    private const val BRIEF_MAX_CJK = 50
    private const val CLEAN_LIMIT = 1_000

    fun stripInvisible(text: String): String = INVISIBLE_AND_BIDI.replace(text, "")

    fun nfkc(text: String): String = Normalizer.normalize(stripInvisible(text), Normalizer.Form.NFKC)

    private fun foldConfusables(text: String): String {
        val sb = StringBuilder(text.length)
        for (c in text) {
            sb.append(CONFUSABLES[c] ?: c)
        }
        return sb.toString()
    }

    fun sensitive(text: String): Boolean {
        if (text.isBlank()) return false
        val stripped = stripInvisible(text)
        val norm = Normalizer.normalize(stripped, Normalizer.Form.NFKC)
        val folded = foldConfusables(norm)
        return SensitiveFilter.hit(norm) != null ||
            SensitiveFilter.hit(folded) != null ||
            authCode(norm) ||
            authCode(folded)
    }

    fun authCode(text: String): Boolean {
        if (text.isBlank()) return false
        val norm = nfkc(text)
        val folded = foldConfusables(norm)
        if (checkAuthSingle(norm)) return true
        if (folded != norm && checkAuthSingle(folded)) return true
        return false
    }

    private fun checkAuthSingle(t: String): Boolean {
        val compactDigits = SPACED_DIGITS.replace(t, "")
        if (MULTILINGUAL_AUTH.containsMatchIn(t)) {
            if (DIGIT_SEQ.containsMatchIn(compactDigits) ||
                t.contains("密码") || t.contains("口令") ||
                t.contains("パスワード") || t.contains("비밀번호") ||
                t.contains("contraseña", ignoreCase = true) ||
                t.contains("mot de passe", ignoreCase = true) ||
                t.contains("passwort", ignoreCase = true) ||
                t.contains("пароль", ignoreCase = true) ||
                t.contains("पासवर्ड")
            ) {
                return true
            }
            if (Regex("[0-9]{4,8}").containsMatchIn(compactDigits)) return true
        }
        if (BANK_MASKED_ACCOUNT.containsMatchIn(t)) return true
        if (BANK_ROUTING_ID.containsMatchIn(t)) return true
        if (CVV_CODE.containsMatchIn(t) || CVV_CODE.containsMatchIn(compactDigits)) return true
        if (BANK_MONEY_PIN.containsMatchIn(t) || BANK_ALERT_REV.containsMatchIn(t)) return true
        if (UNLABELED_PIN_PHRASE.containsMatchIn(t)) return true

        val hasDigitSeq = DIGIT_SEQ.containsMatchIn(t) ||
            DIGIT_SEQ.containsMatchIn(compactDigits) ||
            SPLIT_DIGITS.containsMatchIn(t)

        if (AUTH_KEYWORDS.containsMatchIn(t)) {
            if (hasDigitSeq) return true
            if (Regex("(?:pass[\\s\\-]*word|passwd|passcode|mpin|tpin|upi\\s*pin|atm\\s*pin)", RegexOption.IGNORE_CASE).containsMatchIn(t)) {
                if (Regex("[:=]|\\bis\\b|\\bwas\\b|\\bset\\b|\\bchanged\\b|\\breset\\b", RegexOption.IGNORE_CASE).containsMatchIn(t)) {
                    return true
                }
            }
            if (Regex("do\\s+not\\s+share|never\\s+share", RegexOption.IGNORE_CASE).containsMatchIn(t)) {
                return true
            }
            if (Regex("(?<![A-Za-z])(?:otp|2fa|mfa|totp)(?![A-Za-z])", RegexOption.IGNORE_CASE).containsMatchIn(t)) {
                return true
            }
        }
        if (SPACED_WORD_CODE.containsMatchIn(t) && hasDigitSeq) return true

        if (GENERIC_CODE.containsMatchIn(t) && hasDigitSeq) {
            val cleaned = NOT_AUTH_PREFIX.replace(t, " ")
            if (GENERIC_CODE.containsMatchIn(cleaned)) {
                return true
            }
        }
        return false
    }

    fun brief(text: String): String? {
        val cleaned = WHITESPACE.replace(stripInvisible(text).replace(Regex("\\p{Cc}"), " "), " ").trim()
        if (cleaned.isEmpty()) return null
        val capped = capCodePoints(cleaned, CLEAN_LIMIT)
        if (sensitive(capped)) return null
        val max = if (mostlyCjk(capped)) BRIEF_MAX_CJK else BRIEF_MAX
        return capCodePoints(capped, max)
    }

    private fun mostlyCjk(text: String): Boolean {
        var nonSpace = 0
        var cjk = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            if (Character.isWhitespace(cp)) continue
            nonSpace++
            val block = Character.UnicodeBlock.of(cp)
            if (block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
                block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A ||
                block == Character.UnicodeBlock.HIRAGANA ||
                block == Character.UnicodeBlock.KATAKANA ||
                block == Character.UnicodeBlock.HANGUL_SYLLABLES ||
                block == Character.UnicodeBlock.HANGUL_JAMO
            ) {
                cjk++
            }
        }
        return nonSpace > 0 && cjk * 10 >= nonSpace * 3
    }

    private fun capCodePoints(text: String, maxPoints: Int): String {
        if (maxPoints <= 0 || text.isEmpty()) return ""
        var count = 0
        var i = 0
        while (i < text.length && count < maxPoints) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            count++
        }
        return if (i >= text.length) text else text.substring(0, i)
    }
}
