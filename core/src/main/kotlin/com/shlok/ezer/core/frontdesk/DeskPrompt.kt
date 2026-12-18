package com.shlok.ezer.core.frontdesk

import com.shlok.ezer.core.prompt.PersonaPrompt
import com.shlok.ezer.core.prompt.Prompts

data class DeskPersona(val assistant: String = PersonaPrompt.DEFAULT_NICKNAME, val layer: String? = null)

object DeskPrompt {
    
    fun user(spoken: Boolean, persona: DeskPersona = DeskPersona(), toolIndex: String = "", via: String? = null): String {
        val name = PersonaPrompt.nickname(persona.assistant)
        val body = listOfNotNull(
            Prompts.fill(Prompts.role("front_desk"), mapOf("assistant" to name)),
            if (spoken) null else Prompts.role("front_desk_text").trimEnd(),
            via?.let { Prompts.fill(Prompts.role("front_desk_via"), mapOf("client" to client(it))) },
            if (name == PersonaPrompt.DEFAULT_NICKNAME) null else Prompts.fill(Prompts.read("persona/renamed.md"), mapOf("assistant" to name)),
            persona.layer,
            toolIndex.ifBlank { null },
        ).joinToString("\n\n")
        return if (spoken) LlmBrain.SPOKEN_STYLE + "\n\n" + body else body
    }

    
    private fun client(raw: String): String =
        if (raw.any(Char::isLetterOrDigit)) PersonaPrompt.nickname(raw) else "another assistant"

    
    fun phone(brief: String, policy: String): String =
        LlmBrain.SPOKEN_STYLE + "\n\n" +
            Prompts.fill(Prompts.role("front_desk_phone"), mapOf("brief" to brief, "policy" to policy))
}
