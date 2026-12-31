package com.shlok.ezer.core.engine.agent.context

import java.util.Locale
import kotlinx.serialization.json.Json

/** Looks up what is written for a language: first with its script, then for the language alone. */
internal fun <T> Map<String, T>.forLanguage(tag: String?): T? {
    val parts = tag.orEmpty().trim().lowercase().split('-', '_')
    // Android still names Indonesian the old way.
    val language = if (parts[0] == "in") "id" else parts[0]
    return parts.drop(1).firstNotNullOfOrNull { this["$language-$it"] } ?: this[language]
}

/** Tells a model in which language to think and answer. Said in that language where `text/reply-language.json` has it: models keep to it better then. */
internal object LanguageDirective {
    private const val TITLE = "## Communication & Reasoning Language\n"
    private val written: Map<String, String> by lazy {
        val file = checkNotNull(LanguageDirective::class.java.getResourceAsStream("/text/reply-language.json")) { "missing text/reply-language.json" }
        Json.decodeFromString(file.bufferedReader().use { it.readText() })
    }

    /** Without a language, or with one nobody knows, it is that of the user's own words. */
    fun of(languageTag: String?): String {
        val tag = languageTag.orEmpty().trim().lowercase()
        written.forLanguage(tag)?.let { return it }
        val locale = Locale.forLanguageTag(tag)
        val name = locale.getDisplayLanguage(Locale.ENGLISH).takeIf { tag != "system" && it.isNotEmpty() && !it.equals(locale.language, ignoreCase = true) }
        return TITLE + if (name == null) "Always mirror the language of the user's prompt for all internal thinking, progress notes, tool call reasons, and final replies."
        else "You must think, formulate all progress notes, tool call reasons, and final replies in $name."
    }
}
