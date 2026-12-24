package com.shlok.ezer.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class DrawerDockTest {
    private val keys = listOf("connect", "channels", "saved", "plans", "files", "browser", "mini", "calls", "teach")

    @Test fun anEarlierOrderIsKept() {
        val before = listOf("connect", "calls", NAV_DIVIDER, "saved", "channels", "plans", "files", "browser", "mini", "teach")
        assertEquals(before - NAV_DIVIDER, dockOrder(before, keys))
        val again = dockSaved(dockOrder(before, keys), 4)
        assertEquals(before - NAV_DIVIDER, dockOrder(again, keys))
    }

    @Test fun everyFeatureStaysInTheDockWhateverIsMoved() {
        var order = dockOrder(null, keys)
        for (key in keys) for (to in keys.indices) {
            order = dockOrder(dockSaved(moveNav(order, key, to), 4), keys)
            assertEquals(to, order.indexOf(key))
            assertEquals(keys.toSet(), order.toSet())
        }
    }

    @Test fun aFingerFindsTheCellUnderIt() {
        assertEquals(0, dockSlot(1f, 1f, 80f, 70f, 4, 9))
        assertEquals(7, dockSlot(319f, 71f, 80f, 70f, 4, 9))
        assertEquals(8, dockSlot(10f, 150f, 80f, 70f, 4, 9))
        assertNull("an empty place in the last row", dockSlot(100f, 150f, 80f, 70f, 4, 9))
        assertNull(dockSlot(321f, 10f, 80f, 70f, 4, 9))
        assertNull(dockSlot(-1f, 10f, 80f, 70f, 4, 9))
        assertNull(dockSlot(10f, 10f, 0f, 0f, 4, 9))
    }

    @Test fun cellsStayWideEnoughForAFinger() {
        for (width in listOf(180f, 250f, 280f, 312f, 336f, 400f)) for (scale in listOf(0.85f, 1f, 1.3f, 2f)) {
            val columns = dockColumns(width, scale)
            assertTrue("$width at $scale", columns >= 3 && (width / columns >= 48f))
        }
    }

    @Test fun chatsAreGroupedByTheDayTheyWereUsed() {
        val zone = ZoneId.of("Europe/Vienna")
        fun at(y: Int, m: Int, d: Int, h: Int, min: Int) = LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()
        val now = at(2026, 3, 30, 0, 5) // Just after midnight, the day after clocks changed.
        fun day(ms: Long) = chatDay(ms, now, zone)
        assertEquals(ChatDay.Today, day(at(2026, 3, 30, 0, 1)))
        assertEquals("a clock that was ahead", ChatDay.Today, day(at(2026, 4, 2, 9, 0)))
        assertEquals("not saved yet", ChatDay.Today, day(0L))
        assertEquals(ChatDay.Yesterday, day(at(2026, 3, 29, 23, 59)))
        assertEquals(ChatDay.Week, day(at(2026, 3, 28, 12, 0)))
        assertEquals(ChatDay.Week, day(at(2026, 3, 24, 0, 0)))
        assertEquals(ChatDay.Month, day(at(2026, 3, 23, 23, 59)))
        assertEquals(ChatDay.Earlier, day(at(2026, 2, 1, 0, 0)))
    }

    @Test fun lettingGoDependsOnHowFarTheRowWasPulled() {
        assertEquals(SwipeAct.None, swipeAct(40f, 300f))
        assertEquals(SwipeAct.Archive, swipeAct(100f, 300f))
        assertEquals(SwipeAct.Delete, swipeAct(200f, 300f))
        assertEquals(SwipeAct.None, swipeAct(10f, 0f))
    }

    @Test fun aDeleteIsCarriedOutOnceAndOnlyWhenItCannotBeUndone() {
        val deleted = mutableListOf<String>()
        val undo = DrawerUndo()
        undo.put(ArchiveUndo("a", "A", deleted = true), deleted::add)
        assertEquals(setOf("a"), undo.leaving)
        assertEquals(emptyList<String>(), deleted)
        undo.put(ArchiveUndo("b", "B"), deleted::add)
        assertEquals(listOf("a"), deleted)
        assertEquals("an archived chat is not hidden twice", emptySet<String>(), undo.leaving)
        undo.finish(deleted::add)
        undo.put(ArchiveUndo("c", "C", deleted = true), deleted::add)
        assertEquals("c", undo.take()?.id)
        undo.finish(deleted::add)
        assertEquals(listOf("a"), deleted)
    }

    @Test fun onlyTheNewestDayIsOpenUntilSomeoneChooses() {
        var kept = emptySet<String>()
        val folds = DrawerFolds(kept) { kept = it }
        assertEquals(false, folds.closed("Today", first = true))
        assertEquals(true, folds.closed("Week", first = false))
        folds.toggle("Today", first = true)
        folds.toggle("Week", first = false)
        val later = DrawerFolds(kept) {}
        assertEquals("a choice is kept", true, later.closed("Today", first = true))
        assertEquals(false, later.closed("Week", first = false))
        assertEquals("a choice counts even when the group becomes the first one", false, later.closed("Week", first = true))
        folds.toggle("Today", first = true)
        assertEquals(false, folds.closed("Today", first = true))
        assertEquals(2, kept.size)
    }
}
