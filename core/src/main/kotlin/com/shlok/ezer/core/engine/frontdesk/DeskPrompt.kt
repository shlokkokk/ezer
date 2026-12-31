package com.shlok.ezer.core.engine.frontdesk

import com.shlok.ezer.core.engine.prompt.PersonaPrompt
import com.shlok.ezer.core.engine.prompt.Prompts

/** Who is talking: the name the user gave, and [layer], how they want to be talked to. */
data class DeskPersona(val assistant: String = PersonaPrompt.DEFAULT_NICKNAME, val layer: String? = null)

/** The instructions of the front desk. */
object DeskPrompt {
    /** For the user, in a call ([spoken]) or a chat. [via]: the name of another assistant that writes for them. */
    fun user(spoken: Boolean, persona: DeskPersona = DeskPersona(), toolIndex: String = "", via: String? = null): String {
        val name = PersonaPrompt.nickname(persona.assistant)
        return buildList {
            if (spoken) add(LlmBrain.SPOKEN_STYLE)
            add(filled("front_desk", "assistant" to name))
            if (!spoken) add(Prompts.role("front_desk_text").trimEnd())
            if (via != null) add(filled("front_desk_via", "client" to clientName(via)))
            if (name != PersonaPrompt.DEFAULT_NICKNAME) add(Prompts.fill(Prompts.read("persona/renamed.md"), mapOf("assistant" to name)))
            persona.layer?.let(::add)
            if (toolIndex.isNotBlank()) add(toolIndex)
        }.joinToString(BETWEEN)
    }

    /** For a phone call with someone else, for the user. */
    fun phone(brief: String, policy: String): String =
        LlmBrain.SPOKEN_STYLE + BETWEEN + filled("front_desk_phone", "brief" to brief, "policy" to policy)

    private const val BETWEEN = "\n\n"

    private fun filled(role: String, vararg values: Pair<String, String>): String = Prompts.fill(Prompts.role(role), values.toMap())

    /** The other assistant chose this name itself, so it is cleaned like one. */
    private fun clientName(raw: String): String = if (raw.none(Char::isLetterOrDigit)) "another assistant" else PersonaPrompt.nickname(raw)
}
