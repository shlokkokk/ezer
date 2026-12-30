package com.shlok.ezer.core.engine.proactive

import com.shlok.ezer.core.engine.memory.SensitiveFilter
import java.lang.Character.UnicodeScript
import java.text.Normalizer

/**
 * Finds login codes, passwords and PINs in notifications, so that they are never kept or sent to a model. Amounts, order numbers and masked
 * account numbers are not secrets: a text that is stopped here is one the user never hears about, so every rule needs a word for a code or a
 * password right next to the code itself.
 */
internal object LearnText {
    private val HIDDEN = Regex("[\\u00AD\\u061C\\u180E\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2069\\uFEFF]")

    fun nfkc(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFKC)

    fun sensitive(full: String): Boolean = SensitiveFilter.hit(full) != null || readings(full).any { SensitiveFilter.hit(it) != null || holdsCode(it) }

    fun authCode(nfkc: String): Boolean = readings(nfkc).any(::holdsCode)

    /** The text as it is, and as a person reads it who does not notice hidden signs, borrowed letters and "o t p". */
    private fun readings(s: String): Set<String> {
        val plain = nfkc(s).lowercase()
        val seen = plain.replace(HIDDEN, "")
        val latin = String(CharArray(seen.length) { LOOK_ALIKE[seen[it]] ?: seen[it] })
        return linkedSetOf(plain, plain.replace(HIDDEN, " "), seen, latin, together(latin))
    }

    /** Cyrillic and Greek letters that look like Latin ones. */
    private val LOOK_ALIKE: Map<Char, Char> = "авекмнорстухіјѕοαετρικν".zip("abekmhopctyxijsoaetpikv").toMap()

    private val LETTERS_APART = Regex("(?<![\\p{L}\\p{N}])[a-z](?: [a-z]){2,}(?![\\p{L}\\p{N}])")
    private val DIGITS_APART = Regex("(?<![\\p{L}\\p{Nd}])\\p{Nd}(?:[ \t-]\\p{Nd}){3,7}(?![ \t-]?\\p{Nd})")

    private fun together(s: String): String =
        s.replace(LETTERS_APART) { it.value.replace(" ", "") }.replace(DIGITS_APART) { it.value.filter(Char::isDigit) }

    // The words

    private const val CODE_WORDS =
        "(?:verification|security|confirmation|login|one-time|auth) ?code|" +
            "セキュリティコード|認証コード|確認コード|" +
            "인증 ?(?:번호|코드)|(?:보안|확인) ?코드|" +
            "验证码|校验码|动态码|安全码|" +
            "c[oó]digo de (?:verificaci[oó]n|verificação|seguridad|segurança|confirmaci[oó]n|confirmação|acceso|acesso)|" +
            "code de (?:vérification|sécurité|connexion|confirmation)|" +
            "(?:bestätigungs|sicherheits|anmelde)code|codice di (?:verifica|sicurezza|accesso)|" +
            "код (?:подтверждения|проверки|доступа|авторизации|безопасности|для входа)|проверочный код|" +
            "kode (?:verifikasi|otp|keamanan|konfirmasi|login|masuk)|" +
            "رمز (?:التحقق|التأكيد|الدخول)|کد (?:تایید|تأیید|ورود)|" +
            "ओटीपी|सत्यापन कोड|ઓટીપી|ওটিপি|ஓடிபி|ఓటీపీ"

    private const val PASSWORD_WORDS =
        "(?<![a-z])(?:password|passcode|passwd|pin)(?![a-z])|(?:ワンタイム)?パスワード|パスコード|비밀번호|密码|口令|" +
            "contraseña|senha|mot de passe|passwort|пароль|kata sandi|كلمة المرور|رمز عبور|पासवर्ड|પાસવર્ડ"

    /** Short words that need nothing but a number after them. */
    private const val SHORT_WORDS =
        "(?<![a-z])(?:otp|totp|mpin|tpin|cvv2?|cvc2?|pin (?:code|number|no\\.?)|one[ -]?time (?:pin|passcode|password))(?![a-z])"

    // The codes

    private const val CODE = "(?:[a-z]{1,3}-)?\\p{Nd}{4,}|\\p{Nd}{3}[ -]\\p{Nd}{3,4}"
    private const val SHORT_CODE = "\\p{Nd}{3,8}(?![\\p{L}\\p{Nd}]|[.,]\\p{Nd})|\\p{Nd}{3}[ -]\\p{Nd}{3,4}"
    private const val PASSWORD = "(?=[a-z0-9]*\\p{Nd})[a-z0-9]{4,}"

    /** What may stand between a word and its code: a few signs and "is". */
    private const val SIGNS = "[ \t:=,(\\[“\"]{0,4}"
    private const val LINK = "$SIGNS(?:(?:is|was|are|es|é|è|est|ist|lautet)(?![a-z])[ \t]*:?[ \t]*|(?:是|为|は|는|은)[ \t]*:?[ \t]*)?"

    private val RULES = listOf(
        "(?:$CODE_WORDS)$LINK(?:$CODE)",
        "(?:$PASSWORD_WORDS)$LINK$PASSWORD",
        "(?:$SHORT_WORDS)$LINK(?:$SHORT_CODE)",
        // "password changed to abcd1234"
        "(?:$PASSWORD_WORDS)[ \t]+(?:(?:is|was|has been)[ \t]+)?(?:now[ \t]+)?(?:changed|(?:re)?set|updated)[ \t]+to$LINK$PASSWORD",
        // "482910 is your login code", "use 482910 as your OTP"
        "(?<!\\p{Nd})\\p{Nd}{4,}[ \t]*is[ \t]+(?:your|my)?[ \t]*(?:$CODE_WORDS|$PASSWORD_WORDS|$SHORT_WORDS)",
        "(?<!\\p{Nd})\\p{Nd}{4,8}[ \t]+as[ \t]+(?:your|the|a)[ \t]+(?:one[ -]?time[ \t]+)?(?:$CODE_WORDS|$PASSWORD_WORDS|$SHORT_WORDS|code(?![a-z]))",
    ).map(::Regex)

    private val CODE_AFTER_WORD = RULES.first()

    /** The word "code" alone. The word before it tells which kind, see [OTHER_CODES]. */
    private val PLAIN_CODE = Regex(
        "(?<![a-z])codes?(?![a-z])" +
            "(?:[ \t]*(?:[:=]|(?:is|was)(?![a-z])[ \t]*:?)[ \t]*(?:$CODE)|[ \t]{1,2}(?:(?:[a-z]{1,3}-)?\\p{Nd}{5,}|\\p{Nd}{3}[ -]\\p{Nd}{3,4}))",
    )
    private val YOUR_CODE = Regex("(?<!\\p{Nd})(?:\\p{Nd}{4,}|\\p{Nd}{3,4}[ -]\\p{Nd}{3,4}) is (?:your|the) (?:[a-z-]+ ){0,3}?(?=code(?![a-z]))")

    /** Codes that open nothing, or nothing of the user's. */
    private val OTHER_CODES = (
        "zip postal post area country dial error status exit return response http " +
            "promo promotion coupon discount voucher invite invitation referral " +
            "pickup collection tracking booking reservation order product item model " +
            "qr bar source color colour dress course class room gate door"
        ).split(' ').toSet()

    private val GAPS = Regex("[ \t]+")
    private val GAPS_IN_NUMBERS = Regex("(?<=\\p{Nd})[ \t]+(?=\\p{Nd})")

    private fun holdsCode(t: String): Boolean =
        RULES.any { it.containsMatchIn(t) } ||
            CODE_AFTER_WORD.containsMatchIn(t.replace(GAPS, "")) || CODE_AFTER_WORD.containsMatchIn(t.replace(GAPS_IN_NUMBERS, "")) ||
            PLAIN_CODE.findAll(t).any { opensSomething(t, it.range.first) } ||
            YOUR_CODE.findAll(t).any { opensSomething(t, it.range.last + 1) }

    private fun opensSomething(t: String, codeAt: Int): Boolean {
        val before = t.substring(0, codeAt).trimEnd(' ', '\t', '-')
        return before.takeLastWhile { it in 'a'..'z' } !in OTHER_CODES
    }

    // The overview

    /** The overview for the page, or null when there is nothing to show. It is searched for secrets before it is cut. */
    fun brief(raw: String): String? {
        val full = NoticeFilter.clean(raw, 1_000)
        if (full.isEmpty() || sensitive(full)) return null
        val max = if (denseScript(full)) LearnTuning.BRIEF_MAX_CJK else LearnTuning.BRIEF_MAX
        val points = full.codePoints().toArray()
        return (if (points.size > max) String(points, 0, max) else full).trim().ifEmpty { null }
    }

    /** Chinese, Japanese and Korean say more with fewer signs. From three signs in ten on, the shorter limit counts. */
    private fun denseScript(s: String): Boolean {
        val signs = s.codePoints().filter { !Character.isWhitespace(it) }.toArray()
        val dense = signs.count { UnicodeScript.of(it) in DENSE }
        return signs.isNotEmpty() && dense * 10 >= signs.size * 3
    }

    private val DENSE = setOf(UnicodeScript.HAN, UnicodeScript.HIRAGANA, UnicodeScript.KATAKANA, UnicodeScript.HANGUL)
}
