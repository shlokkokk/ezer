package com.shlok.ezer.frontdesk

import com.shlok.ezer.EzerApp
import com.shlok.ezer.core.frontdesk.DeskPersona
import com.shlok.ezer.core.prompt.PersonaPrompt
import com.shlok.ezer.settings.FeatureFlags

fun deskPersona(app: EzerApp): DeskPersona {
    val persona = if (FeatureFlags.get(app).persona()) app.personas.active() else null
    val assistant = PersonaPrompt.nickname(persona?.nickname)
    return DeskPersona(assistant, persona?.let { PersonaPrompt.layer(it.name, it.prompt, it.style, assistant) })
}
