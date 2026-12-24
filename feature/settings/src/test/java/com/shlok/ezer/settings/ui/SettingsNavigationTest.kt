package com.shlok.ezer.settings.ui

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsNavigationTest {
    private fun trail(vararg pages: SettingsPage) = SettingsTrail(pages.toList())

    @Test
    fun aPageOpenedDirectlyGoesBackOutOfSettings() {
        for (page in SettingsPage.entries) assertEquals("$page", null, SettingsTrail.from(page).back())
        assertEquals(SettingsPage.Home, SettingsTrail.from(null).page)
    }

    @Test
    fun backReturnsAlongTheWayTaken() {
        val way = listOf(SettingsPage.Assistant, SettingsPage.Proactive, SettingsPage.Permissions, SettingsPage.SelfCheck)
        var t = way.fold(SettingsTrail.from(null)) { trail, page -> trail.open(page) }
        for (page in way.dropLast(1).reversed() + SettingsPage.Home) {
            t = t.back()!!
            assertEquals(page, t.page)
        }
        assertEquals(null, t.back())
    }

    @Test
    fun aSearchResultReturnsToTheSearch() {
        for (page in SettingsPage.entries - SettingsPage.Home) assertEquals("$page", SettingsPage.Home, SettingsTrail.from(null).open(page).back()!!.page)
    }

    @Test
    fun goingToAPageThatIsOpenReturnsToIt() {
        val t = trail(SettingsPage.Home, SettingsPage.PhoneOps, SettingsPage.Permissions)
        assertEquals(trail(SettingsPage.Home, SettingsPage.PhoneOps), t.open(SettingsPage.PhoneOps))
        assertEquals(t, t.open(SettingsPage.Permissions))
    }

    @Test
    fun theWaySurvivesARestartAndPagesThatAreGone() {
        val t = trail(SettingsPage.Home, SettingsPage.PhoneOps, SettingsPage.Permissions)
        val scope = SaverScope { true }
        assertEquals(t, SettingsTrail.Saver.restore(with(SettingsTrail.Saver) { scope.save(t) }!!))
        assertEquals(trail(SettingsPage.Home), SettingsTrail.Saver.restore(listOf("NoSuchPage")))
    }

    /** Every page there is, with the one page it goes back to. A new page has to be added here. */
    @Test
    fun everyPageHasOneHome() {
        val homes = mapOf(
            SettingsPage.Home to listOf(
                SettingsPage.Assistant, SettingsPage.VoiceCalls, SettingsPage.PhoneOps, SettingsPage.Capsule,
                SettingsPage.Connections, SettingsPage.Safety, SettingsPage.App, SettingsPage.WebSearch,
            ),
            SettingsPage.Assistant to listOf(SettingsPage.Recommendations, SettingsPage.Proactive),
            SettingsPage.PhoneOps to listOf(
                SettingsPage.DeviceDirectories, SettingsPage.AppPace, SettingsPage.SelfCheck,
            ),
            SettingsPage.Capsule to listOf(SettingsPage.CapsuleEntries),
            SettingsPage.Connections to listOf(SettingsPage.MessagingChannels, SettingsPage.ComputerAccess, SettingsPage.McpServers),
            SettingsPage.MessagingChannels to listOf(SettingsPage.Telegram, SettingsPage.Discord, SettingsPage.Slack),
            SettingsPage.Safety to listOf(SettingsPage.Permissions, SettingsPage.AppAccess, SettingsPage.People, SettingsPage.Trusted),
            SettingsPage.App to listOf(SettingsPage.Language, SettingsPage.Backup, SettingsPage.Advanced, SettingsPage.Sandbox, SettingsPage.Plugins, SettingsPage.Root, SettingsPage.Developer),
            SettingsPage.Plugins to listOf(SettingsPage.EnvVars),
            SettingsPage.Developer to listOf(SettingsPage.RunStats, SettingsPage.ProactiveDiag),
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
