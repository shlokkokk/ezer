package com.shlok.ezer.cap.phone.shell

import com.shlok.ezer.cap.phone.shell.ParkedPages.Page
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParkedPagesTest {
    private fun page(id: Int, sameApp: Boolean = true, standard: Boolean = true, own: Boolean = false, visible: Boolean = false) =
        Page(id, sameApp, standard, own, visible)

    /** The log of the phone: the chat of WhatsApp lay behind the user's screen, and Android fetched it with a grey flash on the tap. */
    @Test
    fun everyOtherPageStackOfTheAppComesAlongInItsOrder() {
        assertEquals(listOf(896, 880), ParkedPages.toBring(listOf(page(913, sameApp = false), page(896), page(901, sameApp = false), page(880))))
    }

    @Test
    fun whatTheUserSeesAndWhatIsNoAppPageStays() {
        assertEquals(emptyList<Int>(), ParkedPages.toBring(listOf(page(1, visible = true), page(2, standard = false), page(3, own = true))))
        assertEquals(ParkedPages.MOST, ParkedPages.toBring((1..20).map { page(it) }).size)
    }

    @Test
    fun aPageCountsAsUntouchedUntilItIsOpenedAfterTheMove() {
        val b = ParkedPages.Brought(at = 100, ofUser = true)
        assertTrue(b.untouched(100))
        assertTrue(b.untouched(null))
        assertFalse(b.untouched(101))
    }
}
