package com.shlok.ezer.core.engine.agent.end

import com.shlok.ezer.core.engine.agent.context.forLanguage
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The fixed words of a stop summary in one language. `{goal}` stands for the task. */
@Serializable
internal data class StopPhrase(
    val headEmpty: String, val headWithActs: String, val visited: String, val observed: String, val actions: String, val confirmedProgress: String,
    val externalSent: String, val stepsFailed: String, val drafting: String, val tailComplete: String, val tailIncomplete: String, val example: String,
)

/** Read from `text/stop-phrases.json`. One more language there needs no code. */
internal object StopPhrases {
    private val all: Map<String, StopPhrase> by lazy {
        val file = checkNotNull(StopPhrases::class.java.getResourceAsStream("/text/stop-phrases.json")) { "missing text/stop-phrases.json" }
        Json.decodeFromString(file.bufferedReader().use { it.readText() })
    }
    val english: StopPhrase get() = all.getValue("en")
    val languages: Set<String> get() = all.keys

    fun forLanguage(tag: String?): StopPhrase = all.forLanguage(tag) ?: english
}
