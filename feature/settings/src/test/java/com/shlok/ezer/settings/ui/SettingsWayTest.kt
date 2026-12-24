package com.shlok.ezer.settings.ui

import com.shlok.ezer.settings.ui.models.ModelsPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Back from what the search opened leads through every page above it, one by one. */
class SettingsWayTest {
    @Test fun aDeepPageHasEveryPageAboveIt() {
        assertEquals(
            listOf(SettingsPage.Home, SettingsPage.Connections, SettingsPage.MessagingChannels, SettingsPage.Telegram),
            SettingsPage.Telegram.way().trail.pages,
        )
    }

    @Test fun backWalksUpOnePageAtATimeFromEveryResult() {
        for (entry in SettingsSearchIndex.entries) {
            val way = entry.destination.way()
            var at = way.trail
            assertEquals(entry.id, SettingsPage.Home, at.pages.first())
            while (true) {
                val up = at.back() ?: break
                assertEquals("${entry.id}: above ${at.page}", at.page.parent(), up.page)
                at = up
            }
        }
    }

    /** The path under a result names the pages above it, so the way has to be as long. */
    @Test fun theWayIsAsLongAsThePathSays() {
        val sidebar = setOf("plans", "miniapps", "files")
        for (entry in SettingsSearchIndex.entries) {
            if (entry.id in sidebar) continue
            val way = entry.destination.way()
            val above = way.trail.pages.size - 1 + way.routes.size - when (val d = entry.destination) {
                is SettingsDestination.Page -> if (d.item == null) 1 else 0
                // The dialog lies on the app page.
                SettingsDestination.Proxy -> 0
                // The page of its own is not in the routes, they end at the models page.
                is SettingsDestination.ModelsAt -> 0
                is SettingsDestination.ModelRoute -> if (entry.id in setOf("voice_auto_read", "voice_speed", "task_limit", "task_weeks")) 0 else 1
                else -> 1
            }
            // A path can also name the group on the page.
            val inGroup = entry.destination is SettingsDestination.Page && entry.path.size == above + 1
            assertTrue("${entry.id}: ${way.trail.pages} ${way.routes}", entry.path.size == above || inGroup)
        }
    }

    @Test fun everyPlaceInModelsIsFound() {
        val found = SettingsSearchIndex.entries.mapNotNull { (it.destination as? SettingsDestination.ModelsAt)?.place }
        assertEquals(ModelsPlace.entries, found)
    }

    @Test fun webSearchIsReachedThroughModels() {
        assertEquals(listOf(SettingsRoute.Models, SettingsRoute.WebSearch), SettingsPage.WebSearch.way().routes)
        assertTrue(SettingsRoute.ModelRoute(SettingsModelRoute.CallThink).way().routes.size == 2)
    }

    @Test fun aWaitingTrailSurvivesBeingSaved() {
        val scope = androidx.compose.runtime.saveable.SaverScope { true }
        val trail = SettingsPage.Telegram.way().trail
        val saved = with(SettingsTrail.WaitingSaver) { scope.save(trail) }!!
        assertEquals(trail, SettingsTrail.WaitingSaver.restore(saved))
        assertEquals("nothing waits, so nothing is saved", null, with(SettingsTrail.WaitingSaver) { scope.save(null) })
    }
}
