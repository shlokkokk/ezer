package com.shlok.ezer.core.engine.frontdesk

import com.shlok.ezer.core.prompt.PersonaPrompt
import com.shlok.ezer.core.prompt.Prompts

data class DeskPersona(
    val assistant: String = PersonaPrompt.DEFAULT_NICKNAME,
    val layer: String? = null,
)

object DeskPrompt {
    fun user(
        spoken: Boolean,
        persona: DeskPersona = DeskPersona(),
        toolIndex: String? = null,
        via: String? = null,
    ): String {
        val parts = mutableListOf<String>()
        val name = PersonaPrompt.nickname(persona.assistant)
        parts += Prompts.fill(Prompts.role("front_desk"), mapOf("assistant" to name))
        if (!spoken) {
            parts += Prompts.role("front_desk_text")
        }
        val viaClean = via?.trim()?.takeIf { it.isNotEmpty() }
        if (viaClean != null) {
            parts += Prompts.fill(Prompts.role("front_desk_via"), mapOf("client" to viaClean))
        }
        val layerClean = persona.layer?.trim()?.takeIf { it.isNotEmpty() }
        if (layerClean != null) {
            parts += layerClean
        }
        val indexClean = toolIndex?.trim()?.takeIf { it.isNotEmpty() }
        if (indexClean != null) {
            parts += indexClean
        }
        return parts.joinToString("\n\n")
    }

    fun phone(brief: String, policy: String): String =
        Prompts.fill(Prompts.role("front_desk_phone"), mapOf("brief" to brief, "policy" to policy))
}
