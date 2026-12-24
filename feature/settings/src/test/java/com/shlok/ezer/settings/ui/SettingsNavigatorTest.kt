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
        assertNull(SettingsTrail.from(SettingsPage.Capsule).back())
        assertEquals(SettingsPage.Home, SettingsTrail.from(null).open(SettingsPage.Capsule).back()?.page)
    }

    @Test
    fun messagingChannelsBackReturnsToConnections() {
        assertEquals(SettingsPage.Connections, SettingsTrail.from(null).open(SettingsPage.Connections).open(SettingsPage.MessagingChannels).back()?.page)
    }
}
