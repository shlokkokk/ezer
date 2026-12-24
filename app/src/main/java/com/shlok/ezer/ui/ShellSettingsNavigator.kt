package com.shlok.ezer.ui

import com.shlok.ezer.calls.ui.CallPlace
import com.shlok.ezer.settings.ui.SettingsModelRoute
import com.shlok.ezer.settings.ui.SettingsNavigator
import com.shlok.ezer.settings.ui.SettingsPage
import com.shlok.ezer.settings.ui.SettingsRoute

/** The one table from what a settings screen asks for to the page the shell shows. */
internal class ShellSettingsNavigator(
    private val nav: NavStack,
    /** The conversation whose files are listed first. */
    private val filesConversation: () -> String?,
    private val openConversation: (String) -> Unit,
) : SettingsNavigator {
    override fun open(route: SettingsRoute) {
        when (route) {
            SettingsRoute.Models -> nav.push(AppRoute.Models)
            is SettingsRoute.ModelsAt -> {
                route.place.ask()
                nav.push(AppRoute.Models)
            }
            SettingsRoute.WebSearch -> nav.push(AppRoute.Settings(SettingsPage.WebSearch))
            SettingsRoute.Memory -> nav.push(AppRoute.Memory)
            SettingsRoute.Skills -> nav.push(AppRoute.Skills)
            SettingsRoute.Files -> nav.push(AppRoute.Files(filesConversation()))
            SettingsRoute.Plans -> nav.push(AppRoute.Plans)
            SettingsRoute.MiniApps -> nav.push(AppRoute.MiniApps)
            SettingsRoute.About -> nav.push(AppRoute.About)
            SettingsRoute.Personas -> nav.push(AppRoute.Persona)
            SettingsRoute.Voice -> nav.push(AppRoute.VoiceModel)
            SettingsRoute.Calls -> nav.push(AppRoute.Calls())
            is SettingsRoute.CallsAt -> {
                CallPlace.entries.find { it.name == route.place }?.ask()
                nav.push(AppRoute.Calls())
            }
            SettingsRoute.Capsule -> nav.push(AppRoute.Settings(SettingsPage.Capsule))
            is SettingsRoute.Conversation -> {
                openConversation(route.conversationId)
                nav.reset()
            }
            is SettingsRoute.ModelRoute -> nav.push(
                when (route.route) {
                    SettingsModelRoute.Usage -> AppRoute.Usage
                    SettingsModelRoute.Speech -> AppRoute.SpeechModel
                    SettingsModelRoute.Voice -> AppRoute.VoiceModel
                    SettingsModelRoute.CallMode -> AppRoute.CallMode
                    SettingsModelRoute.VoiceServices -> AppRoute.VoiceServices
                    SettingsModelRoute.Image -> AppRoute.ImageModel
                    SettingsModelRoute.Video -> AppRoute.VideoModel
                    SettingsModelRoute.VoicePacks -> AppRoute.VoicePacks
                    SettingsModelRoute.RealtimeVoice -> AppRoute.RealtimeVoice
                    SettingsModelRoute.CallThink -> AppRoute.CallThink
                },
            )
        }
    }
}
