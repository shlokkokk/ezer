package com.shlok.ezer.core.translate

import java.util.Locale
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** [from] is the [EnglishLine.state] this translation was made for. */
data class PackLine(val from: String, val text: String)

/** The texts of one language. [source] names who translated: a model, or people. */
data class LanguagePack(val lang: String, val source: String, val lines: Map<String, PackLine>) {

    /** Lines that still have to be translated, or were made for an English text that has changed since. */
    fun missing(english: Collection<EnglishLine>): List<EnglishLine> =
        english.filter { !it.wordless && (lines[it.id]?.let { line -> line.from != it.state || PackCheck.problems(it, line.text, lang).isNotEmpty() } ?: true) }

    /** Sorted, one line for each text, so a change is easy to read. */
    fun write(): String = buildString {
        fun quoted(text: String) = JsonPrimitive(text).toString()
        append("{\n  \"format\": $FORMAT,\n  \"lang\": ${quoted(lang)},\n  \"source\": ${quoted(source)},\n  \"lines\": {")
        lines.toSortedMap().entries.forEachIndexed { i, (id, line) ->
            append(if (i == 0) "\n" else ",\n").append("    ${quoted(id)}: {\"from\": ${quoted(line.from)}, \"text\": ${quoted(line.text)}}")
        }
        append(if (lines.isEmpty()) "}\n}\n" else "\n  }\n}\n")
    }

    companion object {
        const val FORMAT = 1
        const val MAX_BYTES = 8_000_000
        private val ID = Regex("[a-z_]+\\.[a-z0-9_]+")

        /** The tag in its usual spelling, or null when it names no language or is English. */
        fun tag(text: String): String? = Locale.forLanguageTag(text.trim().replace('_', '-')).takeIf { it.language.length in 2..3 && it.language != "en" }?.toLanguageTag()

        /** Null when this is not a language pack this version can read. Lines that make no sense are left out. */
        fun read(json: String): LanguagePack? {
            val root = try { Json.parseToJsonElement(json) as? JsonObject } catch (e: SerializationException) { null } ?: return null
            fun JsonObject.word(name: String) = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            if ((root["format"] as? JsonPrimitive)?.intOrNull != FORMAT) return null
            val lang = root.word("lang")?.let(::tag) ?: return null
            val lines = (root["lines"] as? JsonObject ?: return null).mapNotNull { (id, value) ->
                val line = value as? JsonObject ?: return@mapNotNull null
                if (!ID.matches(id)) return@mapNotNull null
                id to PackLine(line.word("from") ?: return@mapNotNull null, line.word("text") ?: return@mapNotNull null)
            }
            return LanguagePack(lang, root.word("source").orEmpty().take(80).filterNot(Char::isISOControl), lines.toMap())
        }
    }
}
