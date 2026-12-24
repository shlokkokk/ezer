package com.shlok.ezer.settings.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MessagingChannelsScreenTest {

    @Test
    fun navigationParentsPlaceChannelsUnderMessagingHub() {
        assertEquals(SettingsPage.Connections, SettingsPage.MessagingChannels.parent())
        assertEquals(2, SettingsPage.MessagingChannels.depth())

        for (page in listOf(SettingsPage.Telegram, SettingsPage.Discord, SettingsPage.Slack)) {
            assertEquals(SettingsPage.MessagingChannels, page.parent())
            assertEquals(3, page.depth())
        }
    }

    @Test
    fun countConnectedChannelsCountsOnlyActiveConnections() {
        assertEquals(0, countConnectedChannels(false, false, false))
        assertEquals(1, countConnectedChannels(true, false, false))
        assertEquals(2, countConnectedChannels(false, true, true))
        assertEquals(3, countConnectedChannels(true, true, true))
    }
}
