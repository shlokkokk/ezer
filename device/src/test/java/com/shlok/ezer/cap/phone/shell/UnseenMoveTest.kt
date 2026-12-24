package com.shlok.ezer.cap.phone.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UnseenMoveTest {
    private val steps = mutableListOf<String>()

    private fun run(hides: Boolean = true, unhides: Boolean = true, move: () -> Boolean): Boolean = UnseenMove.run(
        setHidden = { hidden -> steps += if (hidden) "hide" else "show"; if (hidden) hides else unhides },
        move = { steps += "move"; move() }, stillHidden = { steps += "still hidden" },
    )

    @Test
    fun theAppIsHiddenWhileItMoves() {
        assertTrue(run { true })
        assertEquals(listOf("hide", "move", "show"), steps)
    }

    @Test
    fun aMoveThatFailsNeverLeavesTheAppHidden() {
        assertFalse(run { false })
        assertThrows(IllegalStateException::class.java) { run { error("no such task") } }
        assertEquals(listOf("hide", "move", "show", "hide", "move", "show"), steps)
    }

    private fun behind(hides: Boolean = true, moves: Boolean = true, shows: List<Boolean> = listOf(true)): UnseenMove.Behind {
        val answers = shows.iterator()
        return UnseenMove.behind(
            setHidden = { hidden -> steps += if (hidden) "hide" else "show"; if (hidden) hides else answers.next() },
            move = { steps += "move"; moves }, toBack = { steps += "to the back"; true },
        )
    }

    /** Shown before it is at the back, the app lay over the open page for a moment when a task ended. */
    @Test
    fun onTheWayBackTheAppIsAtTheBackBeforeItIsShown() {
        assertEquals(UnseenMove.Behind.Kept, behind())
        assertEquals(listOf("hide", "move", "to the back", "show"), steps)
    }

    @Test
    fun aWayBackThatFailsLeavesNothingHiddenUnnoticed() {
        assertEquals(UnseenMove.Behind.NotMoved, behind(hides = false))
        assertEquals(UnseenMove.Behind.NotMoved, behind(moves = false))
        assertEquals(listOf("hide", "hide", "move", "show"), steps)
        assertEquals(UnseenMove.Behind.Kept, behind(shows = listOf(false, true)))
        assertEquals(UnseenMove.Behind.LeftHidden, behind(shows = listOf(false, false)))
    }

    @Test
    fun theMoveStillHappensOnPhonesThatCannotHide() {
        assertTrue(run(hides = false, unhides = false) { true })
        assertEquals(listOf("hide", "move", "show", "still hidden"), steps)
    }
}
