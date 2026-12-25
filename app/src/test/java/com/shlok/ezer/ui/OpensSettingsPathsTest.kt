package com.shlok.ezer.ui

import com.shlok.ezer.settings.ui.SettingsFinder
import com.shlok.ezer.settings.ui.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpensSettingsPathsTest {
    private val nav = NavStack()
    private val navigator = ShellSettingsNavigator(nav, filesConversation = { null }, openConversation = {})
    private val all = SettingsFinder.ways(settingsOfOtherFeatures, personas = true)

    @Test fun everyWayOpensAPageAndBackReturnsToTheText() {
        for ((way, id) in all) {
            nav.reset()
            openSetting(id, nav, navigator)
            assertTrue("$way opens nothing", nav.canGoBack)
            nav.back()
            assertEquals("back from $way", AppRoute.Chat, nav.current)
            SettingsFinder.forget()
        }
    }

    @Test fun aWayFromAPageAboveTheSettingsComesBackToIt() {
        nav.push(AppRoute.Settings(SettingsPage.VoiceCalls))
        nav.push(AppRoute.SpeechModel)
        openSetting("phone_ops", nav, navigator)
        assertEquals(AppRoute.Settings(SettingsPage.PhoneOps), nav.current)
        nav.back()
        assertEquals(AppRoute.SpeechModel, nav.current)
    }

    @Test fun thePageThatIsOpenIsNoLink() {
        fun ways(at: AppRoute) = waysFrom(at, all).values
        assertFalse("models" in ways(AppRoute.Models))
        assertFalse("model_vision" in ways(AppRoute.Models))
        assertTrue("usage" in ways(AppRoute.Models))
        assertFalse("voice_stt" in ways(AppRoute.SpeechModel))
        assertTrue("models" in ways(AppRoute.SpeechModel))
        assertEquals(all.keys, waysFrom(AppRoute.Chat, all).keys)
    }
}
