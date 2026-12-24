package com.shlok.ezer.ui

import androidx.compose.runtime.saveable.SaverScope
import com.shlok.ezer.settings.ui.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavStackTest {
    @Test fun backReturnsToWhereYouCameFrom() {
        val nav = NavStack()
        assertEquals(AppRoute.Chat, nav.current)
        assertFalse(nav.canGoBack)
        assertFalse(nav.back())

        nav.push(AppRoute.Memory)
        assertTrue(nav.back())
        assertEquals(AppRoute.Chat, nav.current)
        nav.push(AppRoute.Settings())
        nav.push(AppRoute.Memory)
        assertEquals(listOf(AppRoute.Chat, AppRoute.Settings(), AppRoute.Memory), nav.stack)
        nav.back()
        assertEquals(AppRoute.Settings(), nav.current)
    }

    @Test fun samePageIsNotPushedTwice() {
        val nav = NavStack()
        nav.push(AppRoute.PhoneSetup())
        nav.push(AppRoute.PhoneSetup())
        assertEquals(listOf(AppRoute.Chat, AppRoute.PhoneSetup()), nav.stack)
    }

    @Test fun resetAndChatGoBackToTheRoot() {
        val nav = NavStack(listOf(AppRoute.Settings(), AppRoute.Memory))
        assertEquals(listOf(AppRoute.Chat, AppRoute.Settings(), AppRoute.Memory), nav.stack)
        nav.push(AppRoute.Chat)
        assertEquals(listOf(AppRoute.Chat), nav.stack)
        nav.push(AppRoute.Plans)
        nav.reset()
        assertEquals(listOf(AppRoute.Chat), nav.stack)
    }

    @Test fun restoredStackAlwaysStartsWithChat() {
        assertEquals(listOf(AppRoute.Chat, AppRoute.Run("r1")), NavStack(listOf(AppRoute.Chat, AppRoute.Chat, AppRoute.Run("r1"))).stack)
        assertEquals(listOf(AppRoute.Chat), NavStack(emptyList()).stack)
    }

    @Test fun backFromAPageOpenedInTheDrawerReopensTheDrawer() {
        val nav = NavStack()
        nav.pushFromDrawer(AppRoute.Settings())
        nav.push(AppRoute.Memory)
        nav.back()
        assertFalse(nav.reopenDrawer)
        nav.back()
        assertTrue(nav.reopenDrawer)
        nav.drawerReopened()
        assertFalse(nav.reopenDrawer)
    }

    @Test fun pagesNotOpenedFromTheDrawerReturnToChatOnly() {
        val nav = NavStack()
        nav.push(AppRoute.Settings())
        nav.back()
        assertFalse(nav.reopenDrawer)
    }

    @Test fun openingAConversationDoesNotReopenTheDrawer() {
        val nav = NavStack()
        val initialReset = nav.resetSerial
        nav.pushFromDrawer(AppRoute.Plans)
        nav.reset()
        assertEquals(initialReset + 1, nav.resetSerial)
        assertFalse(nav.reopenDrawer)
        nav.push(AppRoute.Settings())
        nav.back()
        assertFalse(nav.reopenDrawer)
    }

    @Test fun callPageComesBackAndLeaves() {
        val nav = NavStack()
        nav.bringToTop(AppRoute.VoiceCall)
        assertEquals(listOf(AppRoute.Chat, AppRoute.VoiceCall), nav.stack)
        nav.push(AppRoute.Run("r1"))
        nav.bringToTop(AppRoute.VoiceCall)
        assertEquals(listOf(AppRoute.Chat, AppRoute.VoiceCall), nav.stack)
        nav.leave(AppRoute.VoiceCall)
        assertEquals(listOf(AppRoute.Chat), nav.stack)
        nav.push(AppRoute.VoiceCall)
        nav.push(AppRoute.CallMode)
        nav.leave(AppRoute.VoiceCall)
        assertEquals(listOf(AppRoute.Chat, AppRoute.CallMode), nav.stack)
        nav.leave(AppRoute.VoiceCall)
        assertEquals(listOf(AppRoute.Chat, AppRoute.CallMode), nav.stack)
    }

    @Test fun savedStackComesBackWithItsDrawerMark() {
        val nav = NavStack()
        nav.pushFromDrawer(AppRoute.Settings())
        nav.push(AppRoute.Memory)
        val back = restore(save(nav))
        assertEquals(nav.stack, back.stack)
        back.back()
        back.back()
        assertTrue("the page came from the drawer before the process ended", back.reopenDrawer)
    }

    @Test fun pageNamesFromAnotherVersionAreDropped() {
        assertEquals(listOf(AppRoute.Chat, AppRoute.Memory), restore(arrayListOf("Chat", "PageOfAnotherVersion", "Memory")).stack)
        assertEquals(listOf(AppRoute.Chat), restore(arrayListOf("PageOfAnotherVersion")).stack)
        assertEquals(listOf(AppRoute.Chat), restore(arrayListOf()).stack)
    }

    @Test fun drawerMarkWithoutAPageIsIgnored() {
        val nav = restore(arrayListOf("Chat", "fromDrawer"))
        nav.push(AppRoute.Settings())
        nav.back()
        assertFalse(nav.reopenDrawer)
    }

    @Test fun showReplacesEverythingAboveChat() {
        val nav = NavStack()
        nav.pushFromDrawer(AppRoute.Settings())
        nav.push(AppRoute.Memory)
        nav.show(AppRoute.Welcome)
        assertEquals(listOf(AppRoute.Chat, AppRoute.Welcome), nav.stack)
        nav.back()
        assertFalse("the drawer page is gone, so its drawer stays closed", nav.reopenDrawer)
        nav.show(AppRoute.Chat)
        assertEquals(listOf(AppRoute.Chat), nav.stack)
    }

    @Test fun bringToTopCutsEverythingAboveThePage() {
        val nav = NavStack()
        nav.push(AppRoute.Settings())
        nav.push(AppRoute.Models)
        nav.push(AppRoute.Usage)
        nav.bringToTop(AppRoute.Settings())
        assertEquals(listOf(AppRoute.Chat, AppRoute.Settings()), nav.stack)
        val resets = nav.resetSerial
        nav.bringToTop(AppRoute.Chat)
        assertEquals(listOf(AppRoute.Chat), nav.stack)
        assertEquals(resets + 1, nav.resetSerial)
    }

    @Test fun leavingTheShownDrawerPageReopensTheDrawer() {
        val nav = NavStack()
        nav.pushFromDrawer(AppRoute.VoiceCall)
        nav.leave(AppRoute.VoiceCall)
        assertEquals(listOf(AppRoute.Chat), nav.stack)
        assertTrue(nav.reopenDrawer)
        nav.leave(AppRoute.Chat)
        assertEquals("Chat is the root and cannot be left", listOf(AppRoute.Chat), nav.stack)
    }

    @Test fun aRepeatOfThePageOnTopShowsWhatItWasOpenedForLast() {
        val nav = NavStack()
        nav.push(AppRoute.Run("r1"))
        nav.push(AppRoute.Run("r2"))
        assertEquals(listOf(AppRoute.Chat, AppRoute.Run("r2")), nav.stack)
        nav.push(AppRoute.Report("r2"))
        nav.bringToTop(AppRoute.Run("r2"))
        assertEquals("the report leads back to the same page, not to a second one", listOf(AppRoute.Chat, AppRoute.Run("r2")), nav.stack)
    }

    @Test fun samePageDeeperInTheStackKeepsItsOwnContent() {
        val nav = NavStack()
        nav.push(AppRoute.Run("r1"))
        nav.push(AppRoute.Report("r1"))
        nav.push(AppRoute.Run("r2"))
        nav.back()
        nav.back()
        assertEquals(AppRoute.Run("r1"), nav.current)
    }

    @Test fun aSettledPageDoesNotOpenItsTargetAgain() {
        val nav = NavStack()
        val opened = AppRoute.Settings(SettingsPage.Capsule, "row")
        nav.push(opened)
        nav.settle(opened, AppRoute.Settings())
        nav.push(AppRoute.Models)
        nav.back()
        assertEquals(AppRoute.Settings(), nav.current)
        nav.settle(opened, AppRoute.Models)
        assertEquals("settling a page that is gone changes nothing", listOf(AppRoute.Chat, AppRoute.Settings()), nav.stack)
    }

    @Test fun everyPageComesBackFromASaveWithItsContent() {
        val full = pages.map { type ->
            when (type) {
                AppRoute.Settings::class.java -> AppRoute.Settings(SettingsPage.Permissions, "row")
                AppRoute.Files::class.java -> AppRoute.Files("c1", fromDrawer = true)
                AppRoute.Run::class.java -> AppRoute.Run("r1")
                AppRoute.Report::class.java -> AppRoute.Report("r1")
                AppRoute.Playback::class.java -> AppRoute.Playback("r1", 7)
                AppRoute.Source::class.java -> AppRoute.Source("r1")
                AppRoute.PhoneSetup::class.java -> AppRoute.PhoneSetup(repair = true)
                AppRoute.Calls::class.java -> AppRoute.Calls("call-1")
                else -> type.getField("INSTANCE").get(null) as AppRoute
            }
        }
        assertEquals("every name belongs to one page", full.size, full.map { it.name }.toSet().size)
        assertEquals(pages.map { it.simpleName }, full.map { it.name })
        assertEquals(full, full.map { AppRouteCodec.decode(AppRouteCodec.encode(it)) })
    }

    @Test fun pagesSavedByTheVersionBeforeOpenWithoutTheirContent() {
        val old = pages.map { it.simpleName }
        val restored = old.associateWith { AppRouteCodec.decode(it) }
        assertEquals("these need an id the old version saved elsewhere", setOf("Run", "Report", "Playback", "Source"),
            restored.filterValues { it == null }.keys)
        restored.forEach { (name, page) -> if (page != null) assertEquals(name, page.name) }
        assertEquals(listOf(AppRoute.Chat, AppRoute.Settings()), restore(arrayListOf("Chat", "Settings", "Run")).stack)
    }

    @Test fun damagedPagesAreDropped() {
        val saved = arrayListOf("{", "{}", "[]", "", """{"type":"com.shlok.ezer.ui.AppRoute.Gone"}""", """{"type":"com.shlok.ezer.ui.AppRoute.Run"}""",
            """{"type":"com.shlok.ezer.ui.AppRoute.Settings","open":"PageOfAnotherVersion"}""", AppRouteCodec.encode(AppRoute.Memory))
        assertEquals(listOf(AppRoute.Chat, AppRoute.Memory), restore(saved).stack)
    }

    private val pages = AppRoute::class.java.declaredClasses.filter { AppRoute::class.java.isAssignableFrom(it) }

    private fun save(nav: NavStack): ArrayList<String> =
        checkNotNull(with(NavStack.Saver) { SaverScope { true }.save(nav) })

    private fun restore(names: ArrayList<String>): NavStack = checkNotNull(NavStack.Saver.restore(names))

    @Test
    fun aPageOpenTwiceKeepsTwoPlacesAndTheChatOne() {
        val once = listOf(AppRoute.Chat, AppRoute.Settings())
        val twice = once + AppRoute.CallMode + AppRoute.Settings()
        assertNotEquals(savedPlace(once), savedPlace(twice))
        assertEquals(savedPlace(once), savedPlace(twice.take(2)))
        assertEquals(savedPlace(listOf(AppRoute.Chat)), savedPlace(once + AppRoute.Chat))
    }
}
