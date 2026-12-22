package com.shlok.ezer.ui

import com.shlok.ezer.settings.ui.SettingsModelRoute
import com.shlok.ezer.settings.ui.SettingsNavigator
import com.shlok.ezer.settings.ui.SettingsPage
import com.shlok.ezer.settings.ui.SettingsRoute

/** The one table from what a settings screen asks for to the page the shell shows. */
internal class ShellSettingsNavigator(
    private val nav: NavStack,
    /** Picks the conversation whose files are listed first. Runs before the files page opens. */
    private val prepareFiles: () -> Unit,
    private val openConversation: (String) -> Unit,
    /** Tells the settings screen which of its own pages to show. */
    private val showSettingsPage: (SettingsPage) -> Unit,
) : SettingsNavigator {
    override fun open(route: SettingsRoute) {
        when (route) {
            SettingsRoute.Models -> nav.push(Route.Models)
            SettingsRoute.Memory -> nav.push(Route.Memory)
            SettingsRoute.Skills -> nav.push(Route.Skills)
            SettingsRoute.Files -> {
                prepareFiles()
                nav.push(Route.Files)
            }
            SettingsRoute.Plans -> nav.push(Route.Plans)
            SettingsRoute.MiniApps -> nav.push(Route.MiniApps)
            SettingsRoute.About -> nav.push(Route.About)
            SettingsRoute.Personas -> nav.push(Route.Persona)
            SettingsRoute.Voice -> nav.push(Route.VoiceModel)
            SettingsRoute.Calls -> nav.push(Route.Calls)
            SettingsRoute.Capsule -> {
                showSettingsPage(SettingsPage.Capsule)
                nav.push(Route.Settings)
            }
            is SettingsRoute.Conversation -> {
                openConversation(route.conversationId)
                nav.reset()
            }
            is SettingsRoute.ModelRoute -> nav.push(
                when (route.route) {
                    SettingsModelRoute.Usage -> Route.Usage
                    SettingsModelRoute.Speech -> Route.SpeechModel
                    SettingsModelRoute.Voice -> Route.VoiceModel
                    SettingsModelRoute.CallMode -> Route.CallMode
                    SettingsModelRoute.VoiceServices -> Route.VoiceServices
                    SettingsModelRoute.Image -> Route.ImageModel
                    SettingsModelRoute.Video -> Route.VideoModel
                },
            )
        }
    }
}
