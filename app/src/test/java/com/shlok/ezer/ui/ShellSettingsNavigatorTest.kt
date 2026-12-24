package com.shlok.ezer.ui

import com.shlok.ezer.calls.ui.CallPlace
import com.shlok.ezer.settings.ui.SettingsModelRoute
import com.shlok.ezer.settings.ui.SettingsPage
import com.shlok.ezer.settings.ui.SettingsRoute
import com.shlok.ezer.settings.ui.SettingsSearchIndex
import com.shlok.ezer.settings.ui.models.ModelsPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs the table [EzerRoot] uses against a real [NavStack] and checks the page that ends up on screen. */
class ShellSettingsNavigatorTest {
    private val log = mutableListOf<String>()
    private val nav = NavStack().apply { push(AppRoute.Settings()) }
    private val navigator = ShellSettingsNavigator(
        nav,
        filesConversation = { "current chat" },
        openConversation = { log += "conversation $it" },
    )

    private val pages: Map<SettingsRoute, AppRoute> = mapOf(
        SettingsRoute.Models to AppRoute.Models,
        SettingsRoute.ModelsAt(ModelsPlace.Decision) to AppRoute.Models,
        SettingsRoute.WebSearch to AppRoute.Settings(SettingsPage.WebSearch),
        SettingsRoute.CallsAt("Persona") to AppRoute.Calls(),
        SettingsRoute.Memory to AppRoute.Memory,
        SettingsRoute.Skills to AppRoute.Skills,
        SettingsRoute.Files to AppRoute.Files("current chat"),
        SettingsRoute.Plans to AppRoute.Plans,
        SettingsRoute.MiniApps to AppRoute.MiniApps,
        SettingsRoute.About to AppRoute.About,
        SettingsRoute.Personas to AppRoute.Persona,
        SettingsRoute.Voice to AppRoute.VoiceModel,
        SettingsRoute.Calls to AppRoute.Calls(),
        SettingsRoute.Capsule to AppRoute.Settings(SettingsPage.Capsule),
        SettingsRoute.Conversation("c1") to AppRoute.Chat,
        SettingsRoute.ModelRoute(SettingsModelRoute.Usage) to AppRoute.Usage,
        SettingsRoute.ModelRoute(SettingsModelRoute.Speech) to AppRoute.SpeechModel,
        SettingsRoute.ModelRoute(SettingsModelRoute.Voice) to AppRoute.VoiceModel,
        SettingsRoute.ModelRoute(SettingsModelRoute.CallMode) to AppRoute.CallMode,
        SettingsRoute.ModelRoute(SettingsModelRoute.VoiceServices) to AppRoute.VoiceServices,
        SettingsRoute.ModelRoute(SettingsModelRoute.Image) to AppRoute.ImageModel,
        SettingsRoute.ModelRoute(SettingsModelRoute.Video) to AppRoute.VideoModel,
        SettingsRoute.ModelRoute(SettingsModelRoute.VoicePacks) to AppRoute.VoicePacks,
        SettingsRoute.ModelRoute(SettingsModelRoute.RealtimeVoice) to AppRoute.RealtimeVoice,
        SettingsRoute.ModelRoute(SettingsModelRoute.CallThink) to AppRoute.CallThink,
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
            nav.push(AppRoute.Settings())
            navigator.open(route)
            assertEquals("$route", page, nav.current)
            if (page !is AppRoute.Settings && page != AppRoute.Chat) {
                nav.back()
                assertEquals("back from $route", AppRoute.Settings(), nav.current)
            }
        }
    }

    @Test fun capsuleShowsTheCapsulePageWithoutStackingSettingsTwice() {
        navigator.open(SettingsRoute.Capsule)
        assertEquals(listOf(AppRoute.Chat, AppRoute.Settings(SettingsPage.Capsule)), nav.stack)
    }

    @Test fun capsuleOpensSettingsFromAnotherPage() {
        nav.push(AppRoute.Models)
        navigator.open(SettingsRoute.Capsule)
        assertEquals(AppRoute.Settings(SettingsPage.Capsule), nav.current)
        nav.back()
        assertEquals(AppRoute.Models, nav.current)
    }

    @Test fun webSearchLiesAboveTheModelsPage() {
        listOf(SettingsRoute.Models, SettingsRoute.WebSearch).forEach(navigator::open)
        assertEquals(listOf(AppRoute.Chat, AppRoute.Settings(), AppRoute.Models, AppRoute.Settings(SettingsPage.WebSearch)), nav.stack)
    }

    @Test fun whatOtherFeaturesAddToTheSearchOpensAndHasItsOwnId() {
        val known = SettingsSearchIndex.entries.map { it.id }
        val all = known + settingsOfOtherFeatures.map { it.id }
        assertEquals(all.distinct(), all)
        for (extra in settingsOfOtherFeatures) {
            assertTrue("${extra.id} leads nowhere", (extra.page == null) != (extra.route == null))
            (extra.route as? SettingsRoute.CallsAt)?.let { CallPlace.valueOf(it.place) }
            assertTrue(extra.id, extra.title().isNotBlank() && extra.path.all { it().isNotBlank() })
        }
    }

    @Test fun filesOpenOnTheCurrentConversation() {
        navigator.open(SettingsRoute.Files)
        assertEquals(AppRoute.Files("current chat", fromDrawer = false), nav.current)
    }

    @Test fun conversationIsOpenedAndTheStackIsCleared() {
        navigator.open(SettingsRoute.Conversation("c1"))
        assertEquals(listOf("conversation c1"), log)
        assertEquals(listOf(AppRoute.Chat), nav.stack)
    }
}
