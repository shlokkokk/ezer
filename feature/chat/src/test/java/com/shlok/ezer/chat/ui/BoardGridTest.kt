package com.shlok.ezer.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardGridTest {
    private val keys = DefaultBoard - "project"
    private val size = BoardSize(160f, 100f, 60f, 40f)

    @Test fun anOrderSavedByTheEarlierBarIsKept() {
        val before = listOf("connect", "calls", NAV_DIVIDER, "saved", "channels", "plans", "files", "browser", "mini", "teach")
        assertEquals(before - NAV_DIVIDER, boardOrder(before, keys, arranged = false))
        assertEquals(before - NAV_DIVIDER, boardOrder(boardSaved(boardOrder(before, keys)), keys))
    }

    @Test fun callsThatTheEarlierBarHidComeAboveTheChatsUntilSomeoneMovesThem() {
        val before = listOf("connect", "channels", "browser", "saved", "plans", NAV_DIVIDER, "files", "mini", "calls", "teach")
        assertEquals(listOf("calls", "connect", "channels", "browser"), boardOrder(before, keys, arranged = false).take(FAVOURITES))
        assertEquals("a choice made on the tiles counts", before - NAV_DIVIDER, boardOrder(before, keys, arranged = true))
        assertTrue("calls" in boardOrder(null, keys).take(FAVOURITES))
    }

    @Test fun everyFeatureStaysWhateverIsMoved() {
        var order = boardOrder(null, keys)
        for (key in keys) for (to in keys.indices) {
            order = boardOrder(boardSaved(moveNav(order, key, to)), keys)
            assertEquals(to, order.indexOf(key))
            assertEquals(keys.toSet(), order.toSet())
        }
    }

    @Test fun aTileThatComesLaterIsAdded() {
        assertEquals(keys + "new", boardOrder(null, keys + "new"))
        assertEquals("project", boardOrder(boardSaved(keys), DefaultBoard).last())
    }

    @Test fun thereIsNeverAHoleOrAnOverlap() {
        for (columns in 1..3) for (count in 0..12) {
            val slots = boardSlots(count, columns)
            assertEquals(count, slots.size)
            for ((place, tiles) in slots.groupBy { it.group to it.row }) {
                assertEquals("$place of $count in $columns", (0 until columns).toList(), tiles.flatMap { it.column until it.column + it.span })
            }
            assertEquals(minOf(count, FAVOURITES), slots.count { it.group == 0 })
            val tops = slots.map { size.top(it, slots) }
            assertEquals(tops.sorted(), tops)
        }
    }

    @Test fun aFingerFindsTheTileUnderIt() {
        val slots = boardSlots(9, 2)
        assertEquals(0, size.at(159f, 41f, slots))
        assertEquals(1, size.at(161f, 41f, slots))
        assertEquals(2, size.at(1f, 141f, slots))
        assertNull("the name of the first group", size.at(10f, 39f, slots))
        assertNull("the name of the second group", size.at(10f, 250f, slots))
        assertEquals(4, size.at(10f, 281f, slots))
        assertEquals("a row is as wide as the board", 8, size.at(300f, 530f, slots))
        assertEquals(580f, size.height(slots))
        assertNull(size.at(10f, 581f, slots))
        assertNull(size.at(-1f, 50f, slots))
        assertNull(size.at(321f, 50f, slots))
        assertNull(size.at(10f, 10f, emptyList()))
        assertEquals(0f, size.height(emptyList()))
    }

    /** Places depend only on their number, so the tile that was moved lies under the finger and nothing moves again. */
    @Test fun aFingerThatIsStillMovesNothingTwice() {
        for (count in listOf(9, 10)) for (columns in 1..2) {
            val slots = boardSlots(count, columns)
            for (from in 0 until count) for (x in 10..310 step 20) for (y in 10..1100 step 25) {
                val to = size.at(x.toFloat(), y.toFloat(), slots) ?: continue
                val moved = moveNav(DefaultBoard.take(count), DefaultBoard[from], to)
                assertEquals(DefaultBoard[from], moved[to])
            }
        }
    }

    @Test fun tilesStandAloneWhereTwoWouldBeTooNarrow() {
        assertEquals(2, boardColumns(296f, 1f))
        assertEquals(2, boardColumns(336f, 1.3f))
        assertEquals(1, boardColumns(336f, 2f))
        assertEquals(1, boardColumns(200f, 1f))
        assertEquals("small text gets no smaller tiles", 1, boardColumns(200f, 0.85f))
    }

    @Test fun thePageMovesOnlyNearItsEnds() {
        assertEquals(0f, edgeScroll(300f, 600f, 70f, 9f))
        assertEquals(-9f, edgeScroll(-20f, 600f, 70f, 9f))
        assertEquals(9f, edgeScroll(600f, 600f, 70f, 9f))
        assertTrue(edgeScroll(565f, 600f, 70f, 9f) in 4f..5f)
        assertEquals("too low to have a middle", 0f, edgeScroll(5f, 100f, 70f, 9f))
    }
}
