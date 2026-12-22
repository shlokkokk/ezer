package com.shlok.ezer.ui

import com.shlok.ezer.settings.ui.SettingsModelRoute
import com.shlok.ezer.settings.ui.SettingsPage
import com.shlok.ezer.settings.ui.SettingsRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs the table [EzerRoot] uses against a real [NavStack] and checks the page that ends up on screen. */
class ShellSettingsNavigatorTest {
    private val log = mutableListOf<String>()
    private val nav = NavStack().apply { push(Route.Settings) }
    private val navigator = ShellSettingsNavigator(
        nav,
        prepareFiles = { log += "files prepared on ${nav.current}" },
        openConversation = { log += "conversation $it" },
        showSettingsPage = { log += "settings page $it" },
    )

    private val pages: Map<SettingsRoute, Route> = mapOf(
        SettingsRoute.Models to Route.Models,
        SettingsRoute.Memory to Route.Memory,
        SettingsRoute.Skills to Route.Skills,
        SettingsRoute.Files to Route.Files,
        SettingsRoute.Plans to Route.Plans,
        SettingsRoute.MiniApps to Route.MiniApps,
        SettingsRoute.About to Route.About,
        SettingsRoute.Personas to Route.Persona,
        SettingsRoute.Voice to Route.VoiceModel,
        SettingsRoute.Calls to Route.Calls,
        SettingsRoute.Capsule to Route.Settings,
        SettingsRoute.Conversation("c1") to Route.Chat,
        SettingsRoute.ModelRoute(SettingsModelRoute.Usage) to Route.Usage,
        SettingsRoute.ModelRoute(SettingsModelRoute.Speech) to Route.SpeechModel,
        SettingsRoute.ModelRoute(SettingsModelRoute.Voice) to Route.VoiceModel,
        SettingsRoute.ModelRoute(SettingsModelRoute.CallMode) to Route.CallMode,
        SettingsRoute.ModelRoute(SettingsModelRoute.VoiceServices) to Route.VoiceServices,
        SettingsRoute.ModelRoute(SettingsModelRoute.Image) to Route.ImageModel,
        SettingsRoute.ModelRoute(SettingsModelRoute.Video) to Route.VideoModel,
    )

    @Test fun everyRouteHasAnExpectedPage() {
        val routeTypes = SettingsRoute::class.java.declaredClasses.filter { SettingsRoute::class.java.isAssignableFrom(it) }.toSet()
        assertTrue("No route types found", routeTypes.size >= 13)
        assertEquals(routeTypes, pages.keys.map { it.javaClass }.toSet())
        assertEquals(SettingsModelRoute.entries.toSet(), pages.keys.filterIsInstance<SettingsRoute.ModelRoute>().map { it.route }.toSet())
    }

    @Test fun everyRouteOpensItsPageAndBackReturnsToSettings() {
        pages.forEach { (route, page) ->
            nav.reset()
            nav.push(Route.Settings)
            navigator.open(route)
            assertEquals("$route", page, nav.current)
            if (page != Route.Settings && page != Route.Chat) {
                nav.back()
                assertEquals("back from $route", Route.Settings, nav.current)
            }
        }
    }

    @Test fun capsuleShowsTheCapsulePageWithoutStackingSettingsTwice() {
        navigator.open(SettingsRoute.Capsule)
        assertEquals(listOf("settings page ${SettingsPage.Capsule}"), log)
        assertEquals(listOf(Route.Chat, Route.Settings), nav.stack)
    }

    @Test fun capsuleOpensSettingsFromAnotherPage() {
        nav.push(Route.Models)
        navigator.open(SettingsRoute.Capsule)
        assertEquals(listOf("settings page ${SettingsPage.Capsule}"), log)
        assertEquals(Route.Settings, nav.current)
    }

    @Test fun filesArePreparedBeforeThePageOpens() {
        navigator.open(SettingsRoute.Files)
        assertEquals(listOf("files prepared on ${Route.Settings}"), log)
    }

    @Test fun conversationIsOpenedAndTheStackIsCleared() {
        navigator.open(SettingsRoute.Conversation("c1"))
        assertEquals(listOf("conversation c1"), log)
        assertEquals(listOf(Route.Chat), nav.stack)
    }
}
