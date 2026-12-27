package com.shlok.ezer.core.safety.gate

import com.shlok.ezer.core.engine.proactive.LearnText
import com.shlok.ezer.core.run.record.Redactor
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Codes, passwords and keys of one task. The model gets a stand-in such as "[code 1]" and can work with that: when it types the stand-in,
 * Ezer writes the real one, and in the answer the user reads the real one. The values live in memory only, for as long as the task runs.
 */
class SecretText {
    private val names = LinkedHashMap<String, String>()
    private val counts = HashMap<String, Int>()

    @Synchronized private fun name(kind: String, value: String): String =
        names.getOrPut(value) { "[$kind ${counts.merge(kind, 1, Int::plus)}]" }

    /** Something that is a code for certain, because it was asked for as one. */
    fun code(value: String) { name("code", value) }

    val any: Boolean @Synchronized get() = names.isNotEmpty()

    fun hide(text: String): String {
        if (text.length < SHORTEST) return text
        var out = KEYS.fold(text) { t, re -> re.replace(t) { name("key", it.value) } }
        if (HINT.containsMatchIn(out)) out = out.split('\n').joinToString("\n", transform = ::line)
        return known(out)
    }

    /** Values that were found before are hidden everywhere. A short one could be a year or an amount, so it has to stand alone. */
    private fun known(text: String): String = synchronized(this) { names.toList() }.fold(text) { t, (value, name) ->
        when {
            t.trim() == value -> t.replace(value, name)
            value.length <= SHORT -> t
            else -> alone(value).replace(t) { name }
        }
    }

    private val patterns = HashMap<String, Regex>()

    /** [value] as a word of its own. A code counts with a space or a dash in it too, as in "482-913". */
    @Synchronized private fun alone(value: String): Regex = patterns.getOrPut(value) {
        val inner = if (value.length > SHORT && value.all(Char::isDigit)) value.toList().joinToString("[ \u00A0-]?") else Regex.escape(value)
        Regex("(?<![\\p{L}\\p{N}])$inner(?![\\p{L}\\p{N}])")
    }

    private fun line(text: String): String {
        var out = PASSWORD.replace(text) { m -> m.groupValues[1] + name("password", m.groupValues[2]) }
        repeat(MOST_IN_LINE) {
            val code = codeIn(out) ?: return out
            out = alone(code).replace(out) { name("code", code) }.also { if (it == out) return out }
        }
        return out
    }

    private fun codeIn(line: String): String? {
        OTP.findAll(line).forEach { m ->
            VerificationCode.find(line)?.let { return it }
            val hit = m.groups.drop(1).firstOrNull { it != null } ?: return@forEach
            val before = line.substring((hit.range.first - 10).coerceAtLeast(0), hit.range.first)
            if (PRICE.containsMatchIn(before)) return@forEach
            return hit.value.filter(Char::isDigit)
        }
        if (!LearnText.authCode(POSTAL.replace(line, " "))) return null
        return VerificationCode.find(line) ?: SOME_CODE.findAll(line).firstOrNull { m ->
            !PRICE.containsMatchIn(line.substring((m.range.first - 10).coerceAtLeast(0), m.range.first))
        }?.value?.let { if (SPLIT.matches(it)) it.filter(Char::isDigit) else it }
    }

    /** Puts the real values back. */
    fun fill(text: String): String {
        if ('[' !in text) return text
        val values = synchronized(this) { names.entries.associate { (value, name) -> name to value } }
        return STAND_IN.replace(text) { values[it.value] ?: it.value }
    }

    /** Whether a code, password or key of this task is in [text]. Also a short one, which [hide] leaves alone inside a sentence. */
    fun holds(text: String): Boolean = fill(text) != text || synchronized(this) { names.keys.toList() }.any { alone(it).containsMatchIn(text) }

    fun hide(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.mapValues { hide(it.value) })
        is JsonArray -> JsonArray(e.map(::hide))
        is JsonPrimitive -> if (e.isString) hide(e.content).let { if (it == e.content) e else JsonPrimitive(it) } else e
    }

    /** For what is written into a field or a message. An address stays as it is, so that no page is opened with a code in it. */
    fun fill(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.mapValues { fill(it.value) })
        is JsonArray -> JsonArray(e.map(::fill))
        is JsonPrimitive -> if (e.isString && !inAddress(e.content)) fill(e.content).let { if (it == e.content) e else JsonPrimitive(it) } else e
    }

    /** A stand-in is part of an address, such as "example.com#[code 1]" or "[code 1].example.com". */
    private fun inAddress(text: String): Boolean = ADDRESS.containsMatchIn(text) ||
        STAND_IN.replace(text, STAND_IN_MARK).split(WHITESPACE).any { STAND_IN_MARK in it && HOST.containsMatchIn(it.replace(STAND_IN_MARK, " ")) }

    private companion object {
        const val STAND_IN_MARK = "\uE000"
        val WHITESPACE = Regex("\\s+")
        val HOST = Regex("[\\p{L}\\p{N}-]+\\.\\p{L}{2,}|(?<!\\d)\\d{1,3}(?:\\.\\d{1,3}){3}(?!\\d)")
        val SPLIT = Regex("\\p{Nd}{3}[ -]\\p{Nd}{3}|\\p{Nd}{4}[ -]\\p{Nd}{4}")
        const val SHORTEST = 4
        const val SHORT = 4
        const val MOST_IN_LINE = 4
        val STAND_IN = Regex("\\[(?:code|password|key) \\d+]")
        val ADDRESS = Regex("://|^\\s*www\\.|^\\s*[\\w-]+(?:\\.[\\w-]+)+[/?]", RegexOption.IGNORE_CASE)
        val HINT = Regex("\\p{Nd}")
        val KEYS = Redactor.KEYS
        private val PRICE = Regex("(?:Rs\\.?|INR|USD|EUR|GBP|[$€£₹])\\s?$", RegexOption.IGNORE_CASE)
        private const val DIGITS = "(?<![\\d.,])(?<!(?:Rs\\.?|INR|USD|EUR|GBP|[$€£₹]) ?)(?<![0-9][ -]{1,3})([0-9]{3}[ -][0-9]{3}|[0-9]{4}[ -][0-9]{4}|[0-9]{4,8})(?![\\d]|[.,]\\d)(?![ -]{1,3}[0-9])"
        val OTP = Regex("(?<![a-z])OTP(?![a-z])[^\\n\\[]{0,40}?$DIGITS|$DIGITS[^0-9\\n\\[]{0,24}?(?<![a-z])OTP(?![a-z])", RegexOption.IGNORE_CASE)
        val SOME_CODE = Regex("(?<![\\p{L}\\p{N}\\[])(?<!\\p{Nd}[ -]{1,3})(?:\\p{Nd}{3}[ -]\\p{Nd}{3}|\\p{Nd}{4}[ -]\\p{Nd}{4}|(?:[A-Za-z]{1,3}-)?\\p{Nd}{4,8})(?!\\p{N})(?![ -]{1,3}\\p{Nd})")

        /** "PIN 560001" is an Indian postal code. */
        private val POSTAL = Regex("(?<![a-z])pin(?:\\s*code)?\\s*[:=-]?\\s*[1-9][0-9]{5}(?!\\d)", RegexOption.IGNORE_CASE)
        val PASSWORD = Regex("((?<![a-z])(?:password|passcode|passwd|pin(?!\\s*(?:code)?\\s*[:=-]?\\s*[1-9][0-9]{5}(?!\\d)))(?![a-z])\\s*(?:is|was|:|=)+\\s*[\"“]?)(?=\\S*\\d)([^\\s\"”,;\\[]{4,64})", RegexOption.IGNORE_CASE)
    }
}
