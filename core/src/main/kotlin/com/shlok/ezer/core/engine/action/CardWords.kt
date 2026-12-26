package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.action.AskWords
import com.shlok.ezer.core.engine.net.UrlHost
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.Irreversible
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot

/** The words the owner reads before a yes. They come from the screen, never from how the model explains it. */
object CardWords {
    fun app(screen: ScreenSnapshot?): String? =
        screen?.packageName?.takeIf { it.isNotBlank() } ?: screen?.web?.url?.let(UrlHost::of)

    /** [typing]: what the step writes before it sends. */
    fun of(hit: Irreversible, nameless: Boolean, screen: ScreenSnapshot?, typing: String?): ConfirmationRequest =
        (if (nameless) AskWords.ofUnknownSpot(screen) else AskWords.ofScreen(hit, screen, typing)).copy(app = app(screen).orEmpty())

    /** Whether the page has at most one field, so that its title says all there is about where the text goes. */
    fun plain(screen: ScreenSnapshot?): Boolean = AskWords.oneField(screen)
}
