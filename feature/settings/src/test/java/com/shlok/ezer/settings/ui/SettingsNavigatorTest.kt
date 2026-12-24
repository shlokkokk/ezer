package com.shlok.ezer.settings.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsNavigatorTest {

    @Test
    fun capsuleRouteIsDistinctFromHomeAndRoutesToCapsulePage() {
        val opened = mutableListOf<SettingsRoute>()
        val navigator = SettingsNavigator { opened += it }

        navigator.open(SettingsRoute.Capsule)
        navigator.open(SettingsRoute.About)

        assertEquals(listOf<SettingsRoute>(SettingsRoute.Capsule, SettingsRoute.About), opened)
    }

    @Test
    fun capsulePageBackReturnsToHomeWhenOpenedDirectly() {
        assertNull(SettingsPage.Capsule.backTo(entry = SettingsPage.Capsule, jump = null))
        assertEquals(SettingsPage.Home, SettingsPage.Capsule.backTo(entry = null, jump = null))
    }

    @Test
    fun messagingChannelsBackReturnsToConnections() {
        assertEquals(SettingsPage.Connections, SettingsPage.MessagingChannels.backTo(entry = null, jump = null))
    }
}
