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

    @Test
    fun theMoveStillHappensOnPhonesThatCannotHide() {
        assertTrue(run(hides = false, unhides = false) { true })
        assertEquals(listOf("hide", "move", "show", "still hidden"), steps)
    }
}
