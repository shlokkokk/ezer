package com.shlok.ezer.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardGridTest {
    private val keys = DefaultBoard - "project"

    @Test fun anOrderSavedByTheEarlierBarIsKept() {
        val before = listOf("connect", "calls", NAV_DIVIDER, "saved", "channels", "plans", "files", "browser", "mini", "teach")
        assertEquals(before - NAV_DIVIDER, boardOrder(before, keys))
        assertEquals(before - NAV_DIVIDER, boardOrder(boardSaved(boardOrder(before, keys)), keys))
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

    /** Every size of every tile that can be chosen, with and without the tile for projects. */
    @Test fun thereIsNeverAHoleOrAnOverlap() {
        for (all in listOf(keys, DefaultBoard)) for (columns in listOf(2, 4)) for (mask in 0 until (1 shl all.size)) {
            val wide = all.filterIndexed { i, _ -> mask and (1 shl i) != 0 }.toSet()
            val cells = boardCells(all, wide, columns)
            assertEquals(all, cells.map { it.key })
            for ((row, tiles) in cells.groupBy { it.row }) {
                assertEquals("row $row of $wide in $columns", (0 until columns).toList(), tiles.flatMap { it.column until it.column + it.span })
            }
            assertTrue(cells.all { it.key !in wide || it.span >= 2 })
        }
        assertEquals(emptyList<BoardCell>(), boardCells(emptyList(), emptySet(), 4))
    }

    @Test fun atFirstThreeFullRowsShowEverything() {
        assertEquals(2, boardCells(keys, DefaultWide, 4).last().row)
        assertEquals(2, boardCells(DefaultBoard, DefaultWide, 4).last().row)
    }

    @Test fun aFingerFindsTheTileUnderIt() {
        val cells = boardCells(keys, DefaultWide, 4)
        assertEquals("calls", boardHit(159f, 1f, 80f, 70f, cells))
        assertEquals("plans", boardHit(161f, 1f, 80f, 70f, cells))
        assertEquals("mini", boardHit(1f, 71f, 80f, 70f, cells))
        assertNull(boardHit(321f, 10f, 80f, 70f, cells))
        assertNull(boardHit(10f, 211f, 80f, 70f, cells))
        assertNull(boardHit(-1f, 10f, 80f, 70f, cells))
        assertNull(boardHit(10f, 10f, 0f, 0f, cells))
    }

    @Test fun aFingerThatIsStillMovesNothingTwice() {
        for (key in keys) for (x in 10..310 step 20) for (y in listOf(35f, 105f, 175f)) {
            var order = boardOrder(null, keys)
            val drag = BoardDrag(key)
            drag.at(x.toFloat(), y, 80f, 70f, order, DefaultWide, 4)?.let { order = it }
            repeat(3) { assertNull("$key at $x, $y", drag.at(x.toFloat(), y, 80f, 70f, order, DefaultWide, 4)) }
        }
    }

    @Test fun aTileCanBeCarriedAwayAndBack() {
        val order = boardOrder(null, keys)
        val drag = BoardDrag("mini")
        assertNull("not off its own place yet", drag.at(20f, 100f, 80f, 70f, order, DefaultWide, 4))
        val away = checkNotNull(drag.at(20f, 10f, 80f, 70f, order, DefaultWide, 4))
        assertEquals("mini", away.first())
        var now: List<String> = away
        for (x in listOf(100f, 180f, 260f)) drag.at(x, 10f, 80f, 70f, now, DefaultWide, 4)?.let { now = it }
        assertTrue(now.indexOf("mini") > 0)
        assertEquals(keys.toSet(), now.toSet())
    }

    @Test fun smallTilesStayWideEnoughForAFinger() {
        for (width in listOf(200f, 256f, 296f, 336f, 400f)) for (scale in listOf(0.85f, 1f, 1.3f, 2f)) {
            assertTrue("$width at $scale", width / boardColumns(width, scale) >= 68f)
        }
    }
}
