package com.shlok.ezer.core.translate

import com.shlok.ezer.core.general.text.MessagePattern
import com.shlok.ezer.core.general.text.MessagePattern.Part

/**
 * Decides whether a translated line may be shown. Translations come from a model or from a file someone sent, so a line that
 * fails here is not repaired and not shown; the reader sees English.
 */
object PackCheck {
    private const val LONGER = 3
    private const val SHORT = 40
    private val ADDRESS = Regex("""https?://[A-Za-z0-9._~:/?#@!$&*+,;=%-]+""")

    /** Names with an underscore, command options, and paths: they work only as they are. */
    private val CODE = Regex("""(?<![\w-])(?:--[a-z][\w-]+|[A-Za-z]+_[A-Za-z_]+|~?/[A-Za-z][\w./-]+)""")
    private val NAMES = (
        "Ezer GitHub Telegram BotFather Discord Slack WhatsApp Android Shizuku Tailscale ChatGPT OpenAI OpenRouter Claude Gemini Codex Cursor Manus " +
            "SuperGrok Cloudflare Bailian DuckDuckGo Alpine Python Markdown MCP API USB URL HTTP JSON PDF HTML ZIP ADB VPN OTLP"
        ).split(' ').map { Regex("(?<![A-Za-z])$it(?![a-z])") to it }

    /** Right-to-left and other marks nobody sees. The joiners U+200C and U+200D are part of normal Persian and Hindi words. */
    private val HIDDEN = setOf('\u200B', '\u200E', '\u200F', '\u2060', '\u061C', '\uFEFF') + ('\u202A'..'\u202E') + ('\u2061'..'\u206F')

    /** What is wrong with [text] as the translation of [english], in words for a translator. Empty when it may be shown. */
    fun problems(english: EnglishLine, text: String, languageTag: String): List<String> {
        val source = english.pattern
        if (text.isBlank()) return if (english.text.isBlank()) emptyList() else listOf("it is empty")
        if (english.text.isBlank()) return listOf("the English is only a space")
        val pattern = try {
            MessagePattern.parse(text)
        } catch (e: MessagePattern.SyntaxError) {
            return listOf(e.message.orEmpty())
        }
        return buildList {
            val wanted = source.values + source.plurals
            val used = pattern.values + pattern.plurals
            (wanted - used).forEach { add("{$it} is missing") }
            (used - wanted).forEach { add("{$it} is not a value of this text") }
            plurals(english, pattern, languageTag)

            val words = words(source.parts)
            val translated = words(pattern.parts)
            if (translated.length > maxOf(words.length * LONGER, words.length + SHORT)) add("it is more than $LONGER times as long as the English")
            if (translated.any { it in HIDDEN || it.isISOControl() && it != '\n' }) add("it has hidden characters")
            if ('\n' in translated && '\n' !in words) add("it has a line break and the English has none")
            if (english.text.takeWhile(Char::isWhitespace) != text.takeWhile(Char::isWhitespace) ||
                english.text.takeLastWhile(Char::isWhitespace) != text.takeLastWhile(Char::isWhitespace)
            ) add("the spaces at the start and the end are not those of the English")

            if (addresses(words) != addresses(translated)) add("the web addresses are not the same")
            CODE.findAll(ADDRESS.replace(words, " ")).map { it.value.trimEnd('.', '-') }.toSet().filterNot { it in translated }.forEach { add("$it has to stay as it is") }
            NAMES.forEach { (pattern, name) -> if (pattern.containsMatchIn(words) && !pattern.containsMatchIn(translated)) add("the name $name has to stay as it is") }
            if ("](" in translated && "](" !in words || translated.count { it == '<' } > words.count { it == '<' }) add("it has markup the English does not have")
        }
    }

    /**
     * The lines of [pack] that may be shown now, by id: words for texts without values, patterns for the others. Below a
     * critical line stands the English, so nobody agrees to something only a wrong translation says.
     */
    fun usable(pack: LanguagePack, english: Map<String, EnglishLine>): Map<String, String> = buildMap {
        pack.lines.forEach { (id, line) ->
            val source = english[id] ?: return@forEach
            if (line.from != source.state || problems(source, line.text, pack.lang).isNotEmpty()) return@forEach
            val text = if (source.critical) line.text + "\n" + source.text else line.text
            put(id, if (source.args.isEmpty()) MessagePattern.parse(text).plain ?: return@forEach else text)
        }
    }

    private fun MutableList<String>.plurals(english: EnglishLine, pattern: MessagePattern, languageTag: String) {
        val needed = PluralForms.of(languageTag)
        inside(pattern.parts).filterIsInstance<Part.Plural>().forEach { plural ->
            if (english.args[plural.name] != "count" && english.args[plural.name] != "number") add("{${plural.name}} is not a number, so it cannot choose a plural")
            val missing = needed - plural.forms.keys
            if (missing.isNotEmpty()) add("the plural of {${plural.name}} needs the forms ${missing.joinToString()}")
        }
        // Where one form serves every number, the number alone is enough.
        if (needed.size > 1) (english.pattern.plurals - pattern.plurals).filter { it in pattern.values }.forEach { add("{$it} needs a plural with the forms ${needed.joinToString()}") }
    }

    /** What a reader sees at most: of a plural, its longest form. */
    private fun words(parts: List<Part>): String = parts.joinToString("") { part ->
        when (part) {
            is Part.Words -> part.text
            is Part.Value -> ""
            Part.Count -> ""
            is Part.Plural -> part.forms.values.map(::words).maxByOrNull { it.length }.orEmpty()
        }
    }

    private fun inside(parts: List<Part>): List<Part> = parts.flatMap { listOf(it) + if (it is Part.Plural) inside(it.forms.values.flatten()) else emptyList() }

    private fun addresses(text: String) = ADDRESS.findAll(text).map { it.value.trimEnd('.', ',', ';', ':', '?', '!') }.toSet()
}
