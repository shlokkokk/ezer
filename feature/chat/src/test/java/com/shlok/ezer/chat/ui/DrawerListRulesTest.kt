package com.shlok.ezer.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class DrawerListRulesTest {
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
