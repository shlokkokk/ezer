package com.shlok.ezer.core.engine.safety.gate

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Redacts OTP codes, passwords, and API keys into stable per-task stand-ins
 * (`[code 1]`, `[password 1]`, `[key 1]`) and restores them only into safe sinks.
 *
 * Fixes:
 * - S7: 4-char known values count wherever they stand alone as a word in [holds].
 * - S8: space/dash split 3-4 digit codes, alphanumeric login codes, passwords without digits,
 *       and multilingual code/password words.
 * - S9: never restores real values into text that has a host/URL touching the stand-in.
 */
class SecretText {
    private val lock = Any()
    private val byValue = LinkedHashMap<String, String>()
    private val byStandIn = LinkedHashMap<String, String>()
    private val counts = mutableMapOf("code" to 0, "password" to 0, "key" to 0)

    val any: Boolean get() = synchronized(lock) { byValue.isNotEmpty() }

    fun code(value: String) {
        val v = value.trim()
        if (v.length < SHORTEST) return
        synchronized(lock) {
            register("code", v)
            val compact = v.filterNot { it == ' ' || it == '-' }
            if (compact.length >= SHORTEST && compact != v) {
                val standIn = byValue[v]!!
                byValue.putIfAbsent(compact, standIn)
            }
        }
    }

    fun hide(text: String): String {
        if (text.isEmpty()) return text
        val lines = text.split('\n')
        return lines.joinToString("\n") { hideLine(it) }
    }

    fun hide(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.mapValues { hide(it.value) })
        is JsonArray -> JsonArray(e.map { hide(it) })
        is JsonPrimitive -> if (e.isString) JsonPrimitive(hide(e.content)) else e
    }

    fun fill(text: String): String {
        if (!text.contains(STAND_IN_MARK)) return text
        if (!any) return text
        if (ADDRESS.containsMatchIn(text)) return text
        return synchronized(lock) {
            STAND_IN.replace(text) { m ->
                val standIn = m.value
                val real = byStandIn[standIn] ?: return@replace standIn
                if (touchesHost(text, m.range.first, m.range.last + 1)) standIn else real
            }
        }
    }

    fun fill(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.mapValues { fill(it.value) })
        is JsonArray -> JsonArray(e.map { fill(it) })
        is JsonPrimitive -> if (e.isString) JsonPrimitive(fill(e.content)) else e
    }

    /**
     * Checks whether [text] carries a known secret value or stand-in (used for outgoing messages).
     * Fixes S7: a 4-character known value counts wherever it stands alone as a word.
     */
    fun holds(text: String): Boolean {
        if (text.isEmpty()) return false
        synchronized(lock) {
            if (byStandIn.keys.any { text.contains(it) }) return true
            val compactText = text.replace(Regex("(?<=\\d)[\\s-](?=\\d)"), "")
            for (secret in byValue.keys) {
                if (containsStandalone(text, secret) || containsStandalone(compactText, secret)) return true
            }
        }
        return false
    }

    private fun hideLine(rawLine: String): String {
        var line = rawLine
        // 1. Replace API keys of known shape.
        for (rx in KEYS) {
            line = rx.replace(line) { m -> synchronized(lock) { register("key", m.value) } }
        }
        // 2. Replace explicit password/passcode/PIN assignments (including non-digit passwords, S8).
        line = PASSWORD.replace(line) { m ->
            val prefix = m.groupValues[1]
            val value = m.groupValues[2]
            if (value.contains(STAND_IN_MARK)) return@replace m.value
            val standIn = synchronized(lock) { register("password", value) }
            prefix + standIn
        }
        // 3. Replace OTP / verification codes (4-8 digits, or split 3-4/3-4 with space/dash, or alnum login codes).
        val hasHint = HINT.containsMatchIn(line)
        var replaced = 0
        if (hasHint) {
            line = OTP.replace(line) { m ->
                if (replaced >= MOST_IN_LINE) return@replace m.value
                val value = m.value
                if (value.contains(STAND_IN_MARK)) return@replace value
                val start = m.range.first
                val before = line.substring((start - 10).coerceAtLeast(0), start)
                if (PRICE_PREFIX.containsMatchIn(before)) return@replace value
                val digitsOnly = value.filter(Char::isDigit)
                if (digitsOnly.length == 6 && PIN_POSTAL.containsMatchIn(before) &&
                    !Regex("\\b(?:otp|login|verify|verification)\\b", RegexOption.IGNORE_CASE).containsMatchIn(line)
                ) return@replace value
                replaced++
                synchronized(lock) {
                    val standIn = register("code", digitsOnly)
                    if (value != digitsOnly) byValue.putIfAbsent(value, standIn)
                    standIn
                }
            }
            if (replaced < MOST_IN_LINE) {
                line = ALNUM_LOGIN_CODE.replace(line) { m ->
                    if (replaced >= MOST_IN_LINE) return@replace m.value
                    val value = m.value
                    if (!value.any(Char::isDigit) || !value.any(Char::isLetter)) return@replace value
                    replaced++
                    synchronized(lock) { register("code", value) }
                }
            }
        }
        // 4. Hide any already-known values appearing elsewhere as standalone words.
        synchronized(lock) {
            val sorted = byValue.entries.sortedByDescending { it.key.length }
            for ((secret, standIn) in sorted) {
                if (secret.length <= SHORT) {
                    if (line.trim() == secret) return standIn
                } else {
                    line = replaceStandalone(line, secret, standIn)
                }
            }
        }
        return line
    }

    private fun register(kind: String, value: String): String {
        byValue[value]?.let { return it }
        val next = (counts[kind] ?: 0) + 1
        counts[kind] = next
        val standIn = "[$kind $next]"
        byValue[value] = standIn
        byStandIn[standIn] = value
        return standIn
    }

    private fun containsStandalone(text: String, needle: String): Boolean {
        if (needle.isEmpty()) return false
        var from = 0
        while (true) {
            val idx = text.indexOf(needle, from)
            if (idx < 0) return false
            val beforeOk = idx == 0 || !text[idx - 1].isLetterOrDigit()
            val afterIdx = idx + needle.length
            val afterOk = afterIdx >= text.length || !text[afterIdx].isLetterOrDigit()
            if (beforeOk && afterOk) return true
            from = idx + 1
        }
    }

    private fun replaceStandalone(text: String, needle: String, replacement: String): String {
        if (needle.isEmpty() || !text.contains(needle)) return text
        val sb = StringBuilder(text.length)
        var from = 0
        while (true) {
            val idx = text.indexOf(needle, from)
            if (idx < 0) {
                sb.append(text, from, text.length)
                break
            }
            val beforeOk = idx == 0 || !text[idx - 1].isLetterOrDigit()
            val afterIdx = idx + needle.length
            val afterOk = afterIdx >= text.length || !text[afterIdx].isLetterOrDigit()
            if (beforeOk && afterOk) {
                sb.append(text, from, idx)
                sb.append(replacement)
                from = afterIdx
            } else {
                sb.append(text, from, idx + 1)
                from = idx + 1
            }
        }
        return sb.toString()
    }

    /**
     * S9: true when a domain/host/URL fragment touches the stand-in (e.g.
     * `evil.com:8080/?c=[code 1]`, `[code 1].evil.com`, `evil.com#[code 1]`, `x evil.com/[code 1]`).
     */
    private fun touchesHost(text: String, start: Int, end: Int): Boolean {
        val beforeStart = (start - 64).coerceAtLeast(0)
        val afterEnd = (end + 64).coerceAtMost(text.length)
        val left = text.substring(beforeStart, start).substringAfterLast(' ')
        val right = text.substring(end, afterEnd).substringBefore(' ')
        val surrounding = left + right
        return HOST.containsMatchIn(left) || HOST.containsMatchIn(right) || HOST.containsMatchIn(surrounding)
    }

    companion object {
        const val STAND_IN_MARK: String = "["
        const val SHORTEST: Int = 4
        const val SHORT: Int = 4
        const val MOST_IN_LINE: Int = 4

        private val WHITESPACE = Regex("\\s+")
        private val HOST = Regex("(?:[A-Za-z0-9-]+\\.[A-Za-z]{2,}|\\d{1,3}(?:\\.\\d{1,3}){3})(?::\\d+)?(?:/|\\?|#|$|\\.)")
        private val STAND_IN = Regex("\\[(?:code|password|key) \\d+]")
        private val ADDRESS = Regex("^(?:https?://|ftp://|mailto:|tel:|sms:|www\\.)\\S+$", RegexOption.IGNORE_CASE)
        private val HINT = Regex(
            "(?:\\b(?:otp|code|passcode|verification|verify|one[\\s-]?time|security\\s+code|login\\s+code|auth\\s+code|2fa|two[\\s-]?factor|ihr\\s+code|codigo|código|код)\\b|कोड|ओटीपी|验证码|인증번호)",
            RegexOption.IGNORE_CASE,
        )
        private val OTP = Regex("(?<![A-Za-z0-9])(?<!\\d[\\s-]{1,3})(?:\\d{3}[\\s-]\\d{3}|\\d{4}[\\s-]\\d{4}|\\d{4,8})(?![A-Za-z0-9])(?![\\s-]{1,3}\\d)")
        private val ALNUM_LOGIN_CODE = Regex("(?<![A-Za-z0-9])[A-Z0-9]{6,8}(?![A-Za-z0-9])")
        private val PASSWORD = Regex(
            "((?:\\b(?:password|passwd|passcode|passwort|contraseña|senha|mot\\s+de\\s+passe|пароль)\\b|पासवर्ड)\\s*(?:is|was|ist|:|=)\\s*)(\\S{4,64})",
            RegexOption.IGNORE_CASE,
        )
        private val PRICE_PREFIX = Regex("(?:[¥\$€£₹]|\\b(?:rs\\.?|inr|usd|eur|gbp))\\s*$", RegexOption.IGNORE_CASE)
        private val PIN_POSTAL = Regex("\\bpin\\s*$", RegexOption.IGNORE_CASE)
        private val KEYS = listOf(
            Regex("\\bsk-[A-Za-z0-9_-]{20,}\\b"),
            Regex("\\bAIza[0-9A-Za-z_-]{30,}\\b"),
            Regex("\\bghp_[0-9A-Za-z]{30,}\\b"),
            Regex("\\bAKIA[0-9A-Z]{16}\\b"),
            Regex("\\bxox[baprs]-[0-9A-Za-z-]{10,}\\b"),
            Regex("\\bBearer\\s+[A-Za-z0-9._-]{20,}\\b"),
        )
    }
}
