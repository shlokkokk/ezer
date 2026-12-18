package com.shlok.ezer.miniapp

import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.FeedDecl
import com.shlok.ezer.core.miniapp.FeedOn
import com.shlok.ezer.core.miniapp.FeedState
import com.shlok.ezer.core.miniapp.LogLine
import com.shlok.ezer.core.miniapp.NotificationOn
import com.shlok.ezer.core.miniapp.ScheduleOn
import com.shlok.ezer.miniapp.ui.FeedControl
import com.shlok.ezer.miniapp.ui.LogBatch
import com.shlok.ezer.miniapp.ui.LogSource
import com.shlok.ezer.miniapp.ui.UndoOutcome
import com.shlok.ezer.miniapp.ui.feedControl
import com.shlok.ezer.miniapp.ui.logBatches
import com.shlok.ezer.miniapp.ui.logSource
import com.shlok.ezer.miniapp.ui.shownApps
import com.shlok.ezer.miniapp.ui.undoOutcome
import org.junit.Assert.assertEquals
import org.junit.Test

class MiniAppManageTest {
    @Test fun undoOutcomeIsHonest() {
        assertEquals(UndoOutcome.Done, undoOutcome(ActionResult.Wrote(5, "undo", listOf(1L))))
        assertEquals(UndoOutcome.Partial, undoOutcome(ActionResult.Wrote(5, "undo", listOf(1L), "skipped later edits: amount")))
        assertEquals(UndoOutcome.EditsRemoved, undoOutcome(ActionResult.Wrote(5, "undo", listOf(1L), "removed later edits: note")))
        assertEquals(UndoOutcome.Partial, undoOutcome(ActionResult.Wrote(5, "undo", listOf(1L, 2L), "skipped later edits: entries#2.amount; removed later edits: entries#1.note")))
        assertEquals(UndoOutcome.AlreadyUndone, undoOutcome(ActionResult.Rejected("already_undone", "x")))
        assertEquals(UndoOutcome.NothingLeft, undoOutcome(ActionResult.Rejected("nothing_to_undo", "x")))
        assertEquals(UndoOutcome.Failed, undoOutcome(ActionResult.Rejected("no_batch", "x")))
        assertEquals(UndoOutcome.Failed, undoOutcome(null))
    }

    @Test fun sourcesAreNamedByKind() {
        assertEquals(LogSource.You, logSource("user"))
        assertEquals(LogSource.Ezer, logSource("ezer:run-1"))
        assertEquals(LogSource.Computer, logSource("mcp"))
        assertEquals(LogSource.Feed, logSource("feed:bank"))
        assertEquals(LogSource.Script, logSource("script:categorize"))
        assertEquals(LogSource.Import, logSource("import"))
        assertEquals(LogSource.Other, logSource("something"))
    }

    @Test fun linesOfOneBatchBecomeOneRowAndOnlyOthersWritesCanBeUndone() {
        val lines = listOf(
            LogLine(4, 400, "feed:bank", "add", "insert", "entries", "entries +2"),
            LogLine(4, 400, "feed:bank", "tag", "insert", "tags", "tags +1"),
            LogLine(3, 300, "ezer:r1", "add", "insert", "entries", "entries +1"),
            LogLine(2, 200, "user", "add", "insert", "entries", "entries +1"),
        )
        assertEquals(
            listOf(
                LogBatch(4, 400, "feed:bank", listOf("add", "tag"), listOf("entries +2", "tags +1"), undoable = true),
                LogBatch(3, 300, "ezer:r1", listOf("add"), listOf("entries +1"), undoable = false),
                LogBatch(2, 200, "user", listOf("add"), listOf("entries +1"), undoable = false),
            ),
            logBatches(lines, undone = setOf(3L)),
        )
    }

    @Test fun notificationFeedWithoutAccessAsksForItFirst() {
        assertEquals(FeedControl.GrantAccess, feedControl(notification = true, enabled = false, authorized = false))
        assertEquals(FeedControl.Switch, feedControl(notification = true, enabled = true, authorized = false))
        assertEquals(FeedControl.Switch, feedControl(notification = true, enabled = false, authorized = true))
        assertEquals(FeedControl.Switch, feedControl(notification = false, enabled = false, authorized = false))
    }

    @Test fun boundAppsWinOverTheManifestsApps() {
        val feed = FeedDecl("notice", "pickup code", FeedOn(notification = NotificationOn(listOf("com.courier"), "x")), "add")
        assertEquals(listOf("com.courier"), shownApps(null, feed))
        assertEquals(listOf("com.courier"), shownApps(FeedState(), feed))
        assertEquals(listOf("com.mine"), shownApps(FeedState(apps = listOf("com.mine")), feed))
        val timed = FeedDecl("daily", "every day", FeedOn(schedule = ScheduleOn(everyMinutes = 60)), "add")
        assertEquals(emptyList<String>(), shownApps(FeedState(apps = listOf("com.mine")), timed))
    }
}
