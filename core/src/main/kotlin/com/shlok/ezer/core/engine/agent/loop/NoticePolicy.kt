package com.shlok.ezer.core.engine.agent.loop

import com.shlok.ezer.core.engine.safety.guard.DIAGNOSTIC_VERBS
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.screen.observation.PlaceKind
import com.shlok.ezer.core.tool.Verb

/** Where a task has come to, so that what is known about it can be looked up. */
internal sealed interface KnowledgeLookup {
    data class App(val pkg: String) : KnowledgeLookup
    data class Site(val host: String) : KnowledgeLookup
}

internal object NoticePolicy {
    private val APP_SEEN = setOf(Verb.Observe, Verb.ListElements, Verb.LaunchApp)
    private val PAGE_SEEN = setOf(Verb.Observe, Verb.ListElements, Verb.Navigate, Verb.ReadPage)

    /** What a model is told about a picture that comes with a result. */
    fun imageNote(verb: Verb?, offScreen: Boolean): String = Feedback[when {
        verb == Verb.ViewPastScreens -> "recalled_note"
        offScreen -> "file_image_note"
        verb in DIAGNOSTIC_VERBS -> "screenshot_note"
        else -> "action_frame_note"
    }]

    fun knowledgeAfter(verb: Verb?, place: Place?, ok: Boolean): List<KnowledgeLookup> = listOfNotNull(when (place?.kind) {
        PlaceKind.App -> KnowledgeLookup.App(place.name).takeIf { verb in APP_SEEN }
        PlaceKind.Site -> KnowledgeLookup.Site(place.name.lowercase().removePrefix("www.")).takeIf { ok && verb in PAGE_SEEN }
        else -> null
    })
}
