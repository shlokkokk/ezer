package com.shlok.ezer.frontdesk

import android.content.Context
import com.shlok.ezer.core.frontdesk.DeskPersona
import com.shlok.ezer.core.prompt.PersonaPrompt
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.settings.PersonaStore

fun deskPersona(context: Context, personas: PersonaStore): DeskPersona {
    val persona = if (FeatureFlags.get(context).persona()) personas.active() else null
    val assistant = PersonaPrompt.nickname(persona?.nickname)
    return DeskPersona(assistant, persona?.let { PersonaPrompt.layer(it.name, it.prompt, it.style, assistant) })
}
