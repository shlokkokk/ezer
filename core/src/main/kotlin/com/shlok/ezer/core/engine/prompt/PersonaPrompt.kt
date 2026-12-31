package com.shlok.ezer.core.engine.prompt

import com.shlok.ezer.core.engine.model.TokenEstimate
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.prompt.PersonaStyle
import java.lang.Character.getType
import java.text.Normalizer
import java.util.Locale

/** How the user wants Ezer to be: the name, the words and the way it talks. None of it may pass for something the app or the phone says. */
object PersonaPrompt {
    const val DEFAULT_NICKNAME: String = "Ezer"
    const val MAX_NAME: Int = 40
    const val MAX_NICKNAME: Int = 24
    const val MAX_PROMPT_CHARS: Int = 4_000
    const val MAX_PROMPT_TOKENS: Int = 3_000

    private val styles: Map<String, String> by lazy { Feedback.parse(Prompts.read("persona/style.md")).toMap() }
    internal val styleKeys: Set<String> get() = styles.keys

    /** The part of the prompt about it. Null when there is nothing to say. */
    fun layer(name: String, body: String, style: PersonaStyle = PersonaStyle.DEFAULT, assistant: String = DEFAULT_NICKNAME): String? {
        val words = content(body, style).ifBlank { return null }
        return Prompts.fill(Prompts.read("persona/layer.md"), mapOf("name" to escapeName(name), "body" to words, "assistant" to nickname(assistant)))
    }

    fun content(body: String, style: PersonaStyle = PersonaStyle.DEFAULT): String =
        listOf(styleLines(style), cleanBody(body)).filterNot(String::isBlank).joinToString("\n\n")

    internal fun styleLines(style: PersonaStyle): String = style.keys().joinToString("\n") { "- ${checkNotNull(styles[it]) { "missing persona style $it" }}" }

    /** The name stands in an attribute of the prompt. */
    internal fun escapeName(name: String): String {
        val line = name.trim().replace(LINE_BREAKS, " ").filterNot { it.isISOControl() || it in DIRECTIONS }.takeWhole(MAX_NAME)
        return buildString { for (c in line) append(ESCAPES[c] ?: c) }
    }

    /** The user's own words, without a tag that would end the part they stand in. */
    internal fun cleanBody(body: String): String {
        val text = body.trim().filterNot { it in DIRECTIONS || it.isISOControl() && it != '\n' && it != '\t' }
        val harmless = OWN_TAG.replace(text) { tag -> buildString { for (c in tag.value) append(when (c) { '<', '\uFF1C' -> "&lt;"; '>', '\uFF1E' -> "&gt;"; else -> c }) } }
        return TokenEstimate.clip(harmless, MAX_PROMPT_TOKENS)
    }

    private val LINE_BREAKS = Regex("[\\r\\n]+")
    private val ESCAPES = mapOf('&' to "&amp;", '<' to "&lt;", '>' to "&gt;", '"' to "&quot;")

    /** Signs that turn the direction of a text and can make it look like another one. */
    private val DIRECTIONS = setOf('\u061C', '\u200E', '\u200F') + ('\u202A'..'\u202E') + ('\u2066'..'\u2069')

    /** `<persona …>` and `</persona>`, also with signs in it that nobody sees. */
    private val OWN_TAG = Regex("(?i)[<\\uFF1C]\\s*/?[\\s\\p{Cf}]*" + "persona".toList().joinToString("\\p{Cf}*") + "(?![\\p{L}\\p{N}_])[^>\\uFF1E]*[>\\uFF1E]")

    /** The name Ezer goes by: [raw] when it can be one, or else [fallback]. */
    fun nickname(raw: String?, fallback: String = DEFAULT_NICKNAME): String = nameIn(raw.orEmpty()).takeIf { it.isNotEmpty() && !imitates(it) } ?: fallback

    /** Whether [raw] stays as it was written. No name at all is fine. */
    fun nicknameAccepted(raw: String): Boolean = raw.isBlank() || nameIn(raw).let { it == raw.trim().replace(SPACES, " ") && !imitates(it) }

    /** Only what names are made of, in any script, and emoji. Signs that could end a sentence or open a tag are left out. */
    private fun nameIn(raw: String): String {
        val kept = StringBuilder()
        var signs = 0
        var hasLetter = false
        for (sign in raw.trim().codePoints()) {
            if (signs == MAX_NICKNAME) break
            val letter = Character.isLetterOrDigit(sign) || getType(sign) == Character.OTHER_SYMBOL.toInt()
            when {
                Character.isWhitespace(sign) || Character.isSpaceChar(sign) -> if (kept.isEmpty() || kept.endsWith(' ')) continue else kept.append(' ')
                letter || sign in BETWEEN || sign in EMOJI_PARTS || getType(sign).toByte() in ACCENTS -> kept.appendCodePoint(sign)
                else -> continue
            }
            signs++
            hasLetter = hasLetter || letter
        }
        return if (hasLetter) kept.toString().trim().trim(JOINER) else ""
    }

    /** Whether a name would make the assistant look like the phone itself: "Android needs you" on the lock screen has to be Android. */
    fun imitates(raw: String): Boolean {
        val latin = Normalizer.normalize(raw, Normalizer.Form.NFKD).lowercase(Locale.ROOT).map { LOOKALIKES[it] ?: it }.joinToString("")
        val words = latin.split(NO_LETTERS).filter(String::isNotEmpty)
        val together = words.joinToString("")
        return together in SYSTEM_NAMES || MAKERS.any { together.startsWith(it) || it in words }
    }

    private const val JOINER = '\u200D'
    private val SPACES = Regex("\\s+")
    private val NO_LETTERS = Regex("[^\\p{L}\\p{N}]+")
    private val BETWEEN = setOf('-', '·', '・', '\'', '’', '\u200C').map(Char::code).toSet()
    private val EMOJI_PARTS = setOf(JOINER.code, 0xFE0F) + (0x1F3FB..0x1F3FF)
    private val ACCENTS = setOf(Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK)
    private val MAKERS = setOf("android", "google")
    private val SYSTEM_NAMES = setOf("system", "systemui", "systemupdate", "settings", "playstore", "playprotect", "playservices", "security", "admin", "administrator")

    /** Greek and Cyrillic letters that look like Latin ones. */
    private val LOOKALIKES = "аеорсухіјѕԁαοрε".zip("aeopcyxijsdaope").toMap()
}
