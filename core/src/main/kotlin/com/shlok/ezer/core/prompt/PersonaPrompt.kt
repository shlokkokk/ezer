package com.shlok.ezer.core.prompt

import com.shlok.ezer.core.engine.model.TokenEstimate
import java.text.Normalizer
import java.util.Locale

object PersonaPrompt {
    const val MAX_NAME = 40
    
    const val DEFAULT_NICKNAME = "Ezer"
    
    const val MAX_NICKNAME = 24
    const val MAX_PROMPT_CHARS = 4_000
    
    const val MAX_PROMPT_TOKENS = 3_000

    private val NEWLINES = Regex("[\\r\\n]+")
    
    private const val SPLIT_WORD = """p\p{Cf}*e\p{Cf}*r\p{Cf}*s\p{Cf}*o\p{Cf}*n\p{Cf}*a"""
    
    private val TAG_LIKE = Regex("""(?i)[<\uFF1C]\s*/?[\s\p{Cf}]*$SPLIT_WORD(?![\p{L}\p{N}_])[^>\uFF1E]*[>\uFF1E]""")
    
    private val BIDI = Regex("[\\u061C\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]")

    
    private val styleText: Map<String, String> by lazy { Feedback.parse(Prompts.read("persona/style.md")).toMap() }

    
    fun layer(
        name: String, body: String, style: PersonaStyle = PersonaStyle.DEFAULT, assistant: String = DEFAULT_NICKNAME,
    ): String? {
        val n = escapeName(name)
        val own = content(body, style)
        if (own.isBlank()) return null
        return Prompts.fill(Prompts.read("persona/layer.md"), mapOf("name" to n, "body" to own, "assistant" to nickname(assistant)))
    }

    
    fun content(body: String, style: PersonaStyle = PersonaStyle.DEFAULT): String =
        listOf(styleLines(style), cleanBody(body)).filter { it.isNotBlank() }.joinToString("\n\n")

    
    fun nickname(raw: String?, fallback: String = DEFAULT_NICKNAME): String = clean(raw).takeUnless { it.isEmpty() || imitates(it) } ?: fallback

    /** Only what names are made of, in any script, and emoji. Signs that could end a sentence or open a tag are left out. */
    private fun clean(raw: String?): String {
        val kept = StringBuilder()
        var count = 0
        var named = false
        var i = 0
        val text = raw.orEmpty().trim()
        while (i < text.length && count < MAX_NICKNAME) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            val type = Character.getType(cp).toByte()
            when {
                Character.isWhitespace(cp) || Character.isSpaceChar(cp) -> if (kept.isNotEmpty() && kept.last() != ' ') { kept.append(' '); count++ }
                Character.isLetterOrDigit(cp) || type == Character.OTHER_SYMBOL -> { kept.appendCodePoint(cp); count++; named = true }
                cp in NICKNAME_MARKS || cp in EMOJI_PARTS || type in COMBINING -> { kept.appendCodePoint(cp); count++ }
            }
        }
        return if (named) kept.toString().trim().trim(ZERO_WIDTH_JOINER) else ""
    }

    
    fun nicknameAccepted(raw: String): Boolean = raw.isBlank() || clean(raw).let { it == raw.trim().replace(SPACES, " ") && !imitates(it) }

    /** Whether a name would make the assistant look like the phone itself: "Android needs you" on the lock screen has to be Android. */
    fun imitates(raw: String): Boolean {
        val plain = Normalizer.normalize(raw, Normalizer.Form.NFKD).lowercase(Locale.ROOT).map { LOOKALIKES[it] ?: it }.joinToString("")
        val words = plain.split(Regex("[^\\p{L}\\p{N}]+")).filter(String::isNotEmpty)
        val joined = words.joinToString("")
        return joined in SYSTEM_NAMES || SYSTEM_STARTS.any(joined::startsWith) || words.any(SYSTEM_STARTS::contains)
    }

    private val SPACES = Regex("\\s+")
    private const val ZERO_WIDTH_JOINER = '\u200D'
    private val NICKNAME_MARKS = setOf('-'.code, '·'.code, '・'.code, '\''.code, '’'.code, 0x200C)
    private val EMOJI_PARTS = setOf(ZERO_WIDTH_JOINER.code, 0xFE0F) + (0x1F3FB..0x1F3FF)
    private val COMBINING = setOf(Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK)
    private val SYSTEM_STARTS = setOf("android", "google")
    private val SYSTEM_NAMES = setOf("system", "systemui", "systemupdate", "settings", "playstore", "playprotect", "playservices", "security", "admin", "administrator")

    /** Greek and Cyrillic letters that look like Latin ones. */
    private val LOOKALIKES = "аеорсухіјѕԁαοрε".zip("aeopcyxijsdaope").toMap()


    
    internal fun styleLines(style: PersonaStyle): String =
        style.keys().joinToString("\n") { key -> "- " + checkNotNull(styleText[key]) { "missing persona style $key" } }

    
    internal val styleKeys: Set<String> get() = styleText.keys

    
    internal fun escapeName(name: String): String = name.trim()
        .replace(NEWLINES, " ")
        .filterNot { it.isISOControl() }
        .replace(BIDI, "")
        .take(MAX_NAME)
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    
    internal fun cleanBody(body: String): String {
        val text = body.trim()
            .filterNot { it.isISOControl() && it != '\n' && it != '\t' }
            .replace(BIDI, "")
            .replace(TAG_LIKE) { m -> m.value.replace(Regex("[<\uFF1C]"), "&lt;").replace(Regex("[>\uFF1E]"), "&gt;") }
        return TokenEstimate.clip(text, MAX_PROMPT_TOKENS)
    }
}
