package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.safety.guard.DIAGNOSTIC_VERBS
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.screen.observation.PlaceKind
import com.shlok.ezer.core.prompt.Feedback
import com.shlok.ezer.core.tool.Verb

internal sealed interface KnowledgeLookup {
    
    data class App(val pkg: String) : KnowledgeLookup
    
    data class Site(val host: String) : KnowledgeLookup
}

internal object NoticePolicy {
    
    private val SITE_RESULT_VERBS = setOf(Verb.Observe, Verb.ListElements, Verb.Navigate, Verb.ReadPage)

    
    fun imageNote(verb: Verb?, offScreen: Boolean): String = when {
        verb == Verb.ViewPastScreens -> Feedback["recalled_note"]
        offScreen -> Feedback["file_image_note"]
        verb in DIAGNOSTIC_VERBS -> Feedback["screenshot_note"]
        else -> Feedback["action_frame_note"]
    }

    
    fun knowledgeAfter(verb: Verb?, place: Place?, ok: Boolean): List<KnowledgeLookup> = when {
        place == null -> emptyList()
        place.kind == PlaceKind.App && (verb == Verb.Observe || verb == Verb.ListElements || verb == Verb.LaunchApp) -> listOf(KnowledgeLookup.App(place.name))
        place.kind == PlaceKind.Site && verb in SITE_RESULT_VERBS && ok -> listOf(KnowledgeLookup.Site(place.name.lowercase().removePrefix("www.")))
        else -> emptyList()
    }
}
