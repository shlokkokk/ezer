package com.shlok.ezer.settings.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsNavigationTest {
    
    @Test
    fun aPageOpenedDirectlyReturnsToWhereItWasOpenedFrom() {
        for ((page, section) in listOf(SettingsPage.Recommendations to SettingsPage.Assistant, SettingsPage.PhoneOps to SettingsPage.Home)) {
            assertEquals("$page opened directly it goes back out of settings", null, page.backTo(page))
            assertEquals("$page opened from its section returns there", section, page.backTo(null))
        }
    }

    @Test
    fun aPageJumpedToReturnsToWhereTheJumpStarted() {
        val jump = SettingsJump(SettingsPage.PhoneOps, SettingsPage.Root)
        assertEquals(SettingsPage.PhoneOps, SettingsPage.Root.backTo(null, jump))
        assertEquals(SettingsPage.Advanced, SettingsPage.Root.backTo(null))
        assertEquals(SettingsPage.Proactive, SettingsPage.Permissions.backTo(null, SettingsJump(SettingsPage.Proactive, SettingsPage.Permissions)))
        assertEquals(SettingsPage.Plugins, SettingsPage.EnvVars.backTo(null, SettingsJump(SettingsPage.Plugins, SettingsPage.EnvVars)))
        assertEquals(SettingsPage.Safety, SettingsPage.Permissions.backTo(null, SettingsJump(SettingsPage.Safety, SettingsPage.Permissions)))
    }

    /** Every page there is, with the one page it goes back to. A new page has to be added here. */
    @Test
    fun everyPageHasOneHome() {
        val homes = mapOf(
            SettingsPage.Home to listOf(
                SettingsPage.Assistant, SettingsPage.VoiceCalls, SettingsPage.PhoneOps, SettingsPage.Capsule,
                SettingsPage.Connections, SettingsPage.Safety, SettingsPage.App, SettingsPage.WebSearch,
            ),
            SettingsPage.Assistant to listOf(SettingsPage.Recommendations, SettingsPage.Proactive, SettingsPage.ProactiveDiag),
            SettingsPage.PhoneOps to listOf(
                SettingsPage.Permissions, SettingsPage.AppAccess, SettingsPage.DeviceDirectories, SettingsPage.AppPace, SettingsPage.SelfCheck,
            ),
            SettingsPage.Capsule to listOf(SettingsPage.CapsuleEntries),
            SettingsPage.Connections to listOf(SettingsPage.MessagingChannels, SettingsPage.ComputerAccess, SettingsPage.McpServers),
            SettingsPage.MessagingChannels to listOf(SettingsPage.Telegram, SettingsPage.Discord, SettingsPage.Slack),
            SettingsPage.Safety to listOf(SettingsPage.EnvVars),
            SettingsPage.App to listOf(SettingsPage.Language, SettingsPage.Backup, SettingsPage.Advanced),
            SettingsPage.Advanced to listOf(SettingsPage.Sandbox, SettingsPage.Plugins, SettingsPage.Root, SettingsPage.Developer),
            SettingsPage.Developer to listOf(SettingsPage.RunStats),
        )
        for ((home, pages) in homes) for (page in pages) assertEquals("$page", home, page.parent())
        assertEquals(SettingsPage.entries.toSet() - SettingsPage.Home, homes.values.flatten().toSet())
        assertEquals(SettingsPage.Home, SettingsPage.Home.parent())
    }

    /** Page names are saved while Android restores the app, and used by links from other pages. */
    @Test
    fun noOldPageNameIsGone() {
        val old = listOf(
            "Home", "Advanced", "AppAccess", "PhoneOps", "MessagingChannels", "Telegram", "Discord", "Slack", "AppPace", "Capsule",
            "CapsuleEntries", "Language", "Recommendations", "Sandbox", "Plugins", "EnvVars", "SelfCheck", "ComputerAccess", "McpServers",
            "Root", "Developer", "DeviceDirectories", "RunStats", "Proactive", "ProactiveDiag", "Backup", "WebSearch", "Permissions",
        )
        assertEquals(emptyList<String>(), old - SettingsPage.entries.map { it.name }.toSet())
    }

    @Test
    fun everyPageReachesHomeWithoutCycles() {
        for (page in SettingsPage.entries) {
            var current = page
            val seen = mutableSetOf<SettingsPage>()
            while (current != SettingsPage.Home) {
                assertTrue("$page has a loop in its back chain:$seen", seen.add(current))
                current = current.parent()
            }
        }
    }
}
