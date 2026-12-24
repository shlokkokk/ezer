package com.shlok.ezer.settings.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.shlok.ezer.ui.components.LocalPageShown

/**
 * How the search opens what it found: like someone who tapped through the pages, so back leads through each page above it.
 * First the settings pages in [trail], then the pages of the shell in [routes].
 */
internal data class SettingsWay(val trail: SettingsTrail, val routes: List<SettingsRoute> = emptyList())

/** The page with all pages above it, from the settings home down. */
internal fun SettingsPage.way(): SettingsWay = when (this) {
    // It is a row of the models page.
    SettingsPage.WebSearch -> SettingsWay(SettingsTrail.from(null), listOf(SettingsRoute.Models, SettingsRoute.WebSearch))
    else -> SettingsWay(SettingsTrail(generateSequence(this) { page -> page.parent().takeIf { it != page } }.toList().reversed()))
}

private fun SettingsPage.then(vararg routes: SettingsRoute) = SettingsWay(way().trail, routes.toList())

internal fun SettingsRoute.way(): SettingsWay = when (this) {
    is SettingsRoute.ModelRoute -> when (route) {
        SettingsModelRoute.Usage, SettingsModelRoute.Image, SettingsModelRoute.Video -> SettingsPage.Home.then(SettingsRoute.Models, this)
        SettingsModelRoute.Speech, SettingsModelRoute.Voice, SettingsModelRoute.CallMode, SettingsModelRoute.VoiceServices, SettingsModelRoute.VoicePacks ->
            SettingsPage.VoiceCalls.then(this)
        SettingsModelRoute.RealtimeVoice, SettingsModelRoute.CallThink ->
            SettingsPage.VoiceCalls.then(SettingsRoute.ModelRoute(SettingsModelRoute.CallMode), this)
    }
    SettingsRoute.Calls, is SettingsRoute.CallsAt, SettingsRoute.Voice -> SettingsPage.VoiceCalls.then(this)
    SettingsRoute.Personas, SettingsRoute.Memory, SettingsRoute.Skills -> SettingsPage.Assistant.then(this)
    SettingsRoute.About -> SettingsPage.App.then(this)
    SettingsRoute.WebSearch -> SettingsPage.WebSearch.way()
    SettingsRoute.Capsule -> SettingsPage.Capsule.way()
    SettingsRoute.Models, is SettingsRoute.ModelsAt, SettingsRoute.Files, SettingsRoute.Plans, SettingsRoute.MiniApps, is SettingsRoute.Conversation ->
        SettingsPage.Home.then(this)
}

internal fun SettingsDestination.way(): SettingsWay = when (this) {
    is SettingsDestination.Page -> page.way()
    SettingsDestination.Models -> SettingsRoute.Models.way()
    is SettingsDestination.ModelsAt -> SettingsRoute.ModelsAt(place).way()
    is SettingsDestination.ModelRoute -> SettingsRoute.ModelRoute(route).way()
    SettingsDestination.Plans -> SettingsRoute.Plans.way()
    SettingsDestination.Files -> SettingsRoute.Files.way()
    SettingsDestination.MiniApps -> SettingsRoute.MiniApps.way()
    SettingsDestination.Calls -> SettingsRoute.Calls.way()
    SettingsDestination.Personas -> SettingsRoute.Personas.way()
    SettingsDestination.Memory -> SettingsRoute.Memory.way()
    SettingsDestination.Skills -> SettingsRoute.Skills.way()
    SettingsDestination.About -> SettingsRoute.About.way()
    // A dialog on the app page.
    SettingsDestination.Proxy -> SettingsPage.App.way()
    is SettingsDestination.Extra -> extra.route?.way() ?: (extra.page ?: SettingsPage.Home).way()
}

/** Where the settings are. */
internal class SettingsPlace(shown: MutableState<SettingsTrail>, behind: MutableState<SettingsTrail?>) {
    var trail by shown

    /** The search opened a page of the shell. What lies between it and the settings home waits here for the way back. */
    private var behind by behind

    fun follow(way: SettingsWay) {
        if (way.routes.isEmpty()) trail = way.trail else behind = way.trail
    }

    fun comeBack() {
        trail = behind ?: return
        behind = null
    }
}

@Composable
internal fun rememberSettingsPlace(first: SettingsPage?): SettingsPlace {
    val trail = rememberSaveable(stateSaver = SettingsTrail.Saver) { mutableStateOf(SettingsTrail.from(first)) }
    val behind = rememberSaveable(stateSaver = SettingsTrail.WaitingSaver) { mutableStateOf<SettingsTrail?>(null) }
    // Usually the settings are put together anew when the page above them closes: then the right page is there from the start.
    val place = remember { SettingsPlace(trail, behind).apply { comeBack() } }
    // Turned back before they were gone.
    val shown = LocalPageShown.current
    LaunchedEffect(shown) { if (shown) place.comeBack() }
    return place
}
