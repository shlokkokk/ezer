package com.shlok.ezer.ui

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavStackTest {
    @Test fun backReturnsToWhereYouCameFrom() {
        val nav = NavStack()
        assertEquals(Route.Chat, nav.current)
        assertFalse(nav.canGoBack)
        assertFalse(nav.back())

        nav.push(Route.Memory)
        assertTrue(nav.back())
        assertEquals(Route.Chat, nav.current)
        nav.push(Route.Settings)
        nav.push(Route.Memory)
        assertEquals(listOf(Route.Chat, Route.Settings, Route.Memory), nav.stack)
        nav.back()
        assertEquals(Route.Settings, nav.current)
    }

    @Test fun samePageIsNotPushedTwice() {
        val nav = NavStack()
        nav.push(Route.PhoneSetup)
        nav.push(Route.PhoneSetup)
        assertEquals(listOf(Route.Chat, Route.PhoneSetup), nav.stack)
    }

    @Test fun resetAndChatGoBackToTheRoot() {
        val nav = NavStack(listOf(Route.Settings, Route.Memory))
        assertEquals(listOf(Route.Chat, Route.Settings, Route.Memory), nav.stack)
        nav.push(Route.Chat)
        assertEquals(listOf(Route.Chat), nav.stack)
        nav.push(Route.Plans)
        nav.reset()
        assertEquals(listOf(Route.Chat), nav.stack)
    }

    @Test fun restoredStackAlwaysStartsWithChat() {
        assertEquals(listOf(Route.Chat, Route.Run), NavStack(listOf(Route.Chat, Route.Chat, Route.Run)).stack)
        assertEquals(listOf(Route.Chat), NavStack(emptyList()).stack)
    }

    @Test fun backFromAPageOpenedInTheDrawerReopensTheDrawer() {
        val nav = NavStack()
        nav.pushFromDrawer(Route.Settings)
        nav.push(Route.Memory)
        nav.back()
        assertFalse(nav.reopenDrawer)
        nav.back()
        assertTrue(nav.reopenDrawer)
        nav.drawerReopened()
        assertFalse(nav.reopenDrawer)
    }

    @Test fun pagesNotOpenedFromTheDrawerReturnToChatOnly() {
        val nav = NavStack()
        nav.push(Route.Settings)
        nav.back()
        assertFalse(nav.reopenDrawer)
    }

    @Test fun openingAConversationDoesNotReopenTheDrawer() {
        val nav = NavStack()
        val initialReset = nav.resetSerial
        nav.pushFromDrawer(Route.Plans)
        nav.reset()
        assertEquals(initialReset + 1, nav.resetSerial)
        assertFalse(nav.reopenDrawer)
        nav.push(Route.Settings)
        nav.back()
        assertFalse(nav.reopenDrawer)
    }

    @Test fun callPageComesBackAndLeaves() {
        val nav = NavStack()
        nav.bringToTop(Route.VoiceCall)
        assertEquals(listOf(Route.Chat, Route.VoiceCall), nav.stack)
        nav.push(Route.Run)
        nav.bringToTop(Route.VoiceCall)
        assertEquals(listOf(Route.Chat, Route.VoiceCall), nav.stack)
        nav.leave(Route.VoiceCall)
        assertEquals(listOf(Route.Chat), nav.stack)
        nav.push(Route.VoiceCall)
        nav.push(Route.CallMode)
        nav.leave(Route.VoiceCall)
        assertEquals(listOf(Route.Chat, Route.CallMode), nav.stack)
        nav.leave(Route.VoiceCall)
        assertEquals(listOf(Route.Chat, Route.CallMode), nav.stack)
    }

    @Test fun savedStackComesBackWithItsDrawerMark() {
        val nav = NavStack()
        nav.pushFromDrawer(Route.Settings)
        nav.push(Route.Memory)
        val back = restore(save(nav))
        assertEquals(nav.stack, back.stack)
        back.back()
        back.back()
        assertTrue("the page came from the drawer before the process ended", back.reopenDrawer)
    }

    @Test fun pageNamesFromAnotherVersionAreDropped() {
        assertEquals(listOf(Route.Chat, Route.Memory), restore(arrayListOf("Chat", "PageOfAnotherVersion", "Memory")).stack)
        assertEquals(listOf(Route.Chat), restore(arrayListOf("PageOfAnotherVersion")).stack)
        assertEquals(listOf(Route.Chat), restore(arrayListOf()).stack)
    }

    @Test fun drawerMarkWithoutAPageIsIgnored() {
        val nav = restore(arrayListOf("Chat", "fromDrawer"))
        nav.push(Route.Settings)
        nav.back()
        assertFalse(nav.reopenDrawer)
    }

    @Test fun showReplacesEverythingAboveChat() {
        val nav = NavStack()
        nav.pushFromDrawer(Route.Settings)
        nav.push(Route.Memory)
        nav.show(Route.Welcome)
        assertEquals(listOf(Route.Chat, Route.Welcome), nav.stack)
        nav.back()
        assertFalse("the drawer page is gone, so its drawer stays closed", nav.reopenDrawer)
        nav.show(Route.Chat)
        assertEquals(listOf(Route.Chat), nav.stack)
    }

    @Test fun bringToTopCutsEverythingAboveThePage() {
        val nav = NavStack()
        nav.push(Route.Settings)
        nav.push(Route.Models)
        nav.push(Route.Usage)
        nav.bringToTop(Route.Settings)
        assertEquals(listOf(Route.Chat, Route.Settings), nav.stack)
        val resets = nav.resetSerial
        nav.bringToTop(Route.Chat)
        assertEquals(listOf(Route.Chat), nav.stack)
        assertEquals(resets + 1, nav.resetSerial)
    }

    @Test fun leavingTheShownDrawerPageReopensTheDrawer() {
        val nav = NavStack()
        nav.pushFromDrawer(Route.VoiceCall)
        nav.leave(Route.VoiceCall)
        assertEquals(listOf(Route.Chat), nav.stack)
        assertTrue(nav.reopenDrawer)
        nav.leave(Route.Chat)
        assertEquals("Chat is the root and cannot be left", listOf(Route.Chat), nav.stack)
    }

    private fun save(nav: NavStack): ArrayList<String> =
        checkNotNull(with(NavStack.Saver) { SaverScope { true }.save(nav) })

    private fun restore(names: ArrayList<String>): NavStack = checkNotNull(NavStack.Saver.restore(names))
}
