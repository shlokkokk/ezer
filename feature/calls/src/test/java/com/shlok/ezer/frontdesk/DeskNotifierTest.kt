package com.shlok.ezer.frontdesk

import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.contracts.SharedFile
import com.shlok.ezer.core.agent.GeneratedPhoto
import com.shlok.ezer.core.agent.GeneratedVideo
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.miniapp.MiniAppMark
import com.shlok.ezer.core.engine.frontdesk.ActionKind
import com.shlok.ezer.core.engine.frontdesk.DeskEvent
import com.shlok.ezer.core.engine.frontdesk.DeskReport
import com.shlok.ezer.strings.EnglishStrings
import com.shlok.ezer.chat.DeskReports
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DeskNotifierTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val texts = EnglishStrings()

    @Test fun sinkAppendsTurnAndNotifies() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        store.append("p", Turn("book a ticket for me", "OK", "desk", deskTasks = listOf("c1")))
        val notices = mutableListOf<DeskNotice>()
        val notifier = DeskNotifier(store) { notices += it }

        notifier.record("p", DeskReport(DeskEvent.Succeeded("c1", "booked for tomorrow morning 8 o'clock ticket"), "book tickets"))

        val last = store.turns("p").last()
        assertEquals(DeskReports.STATUS, last.status)
        assertEquals("", last.userText)
        assertEquals(listOf("c1"), last.deskTasks)
        assertEquals("booked for tomorrow morning 8 o'clock ticket", last.outcome)
        val notice = notices.single()
        assertEquals("p", notice.conversationId)
        assertEquals("book tickets", notice.title)
        assertFalse(notice.needsYou)
    }

    @Test fun needsYouWritesNoRowAndNoSecondNotification() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notices = mutableListOf<DeskNotice>()
        val notifier = DeskNotifier(store) { notices += it }
        notifier.record("p", DeskReport(DeskEvent.NeedsAnswer("c1", "what time train?", null), "book tickets"))
        notifier.record("p", DeskReport(DeskEvent.NeedsAction("c1", ActionKind.Confirm), "book tickets"))
        notifier.record("p", DeskReport(DeskEvent.NeedsAction("c1", ActionKind.Takeover), "book tickets"))
        assertTrue(store.turns("p").isEmpty())
        assertTrue(notices.isEmpty())
    }

    @Test fun prerequisiteStillNotifiesAsNeedsYou() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notices = mutableListOf<DeskNotice>()
        DeskNotifier(store) { notices += it }.record("p", DeskReport(DeskEvent.NeedsAction("c1", ActionKind.Prerequisite), "book tickets"))
        assertTrue(notices.single().needsYou)
    }

    @Test fun everyEventHasCopy() {
        val events = listOf(
            DeskEvent.Started("c"), DeskEvent.Queued("c", 2), DeskEvent.Progress("c", "open calendar"),
            DeskEvent.NeedsAnswer("c", "which day?", listOf("today", "tomorrow")),
            DeskEvent.NeedsAction("c", ActionKind.Confirm),
            DeskEvent.NeedsAction("c", ActionKind.Takeover),
            DeskEvent.NeedsAction("c", ActionKind.Prerequisite),
            DeskEvent.Succeeded("c", "ready"), DeskEvent.Failed("c", "no network"), DeskEvent.Cancelled("c"),
        )
        val lines = events.map(DeskReports::line)
        lines.forEach { assertTrue(it.isNotBlank()) }
        assertTrue(lines[1].contains("2"))
        assertEquals(events.size, lines.toSet().size)
    }

    @Test fun queueStartAndProgressWriteNothing() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notices = mutableListOf<DeskNotice>()
        val notifier = DeskNotifier(store) { notices += it }
        notifier.record("p", DeskReport(DeskEvent.Queued("c1", 1), "check the forecast"))
        notifier.record("p", DeskReport(DeskEvent.Started("c1"), "check the forecast"))
        notifier.record("p", DeskReport(DeskEvent.Progress("c1", "open weather"), "check the forecast"))
        assertTrue(store.turns("p").isEmpty())
        assertTrue(notices.isEmpty())
    }

    @Test fun onlyTheEndingIsWritten() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notifier = DeskNotifier(store) { }
        notifier.record("p", DeskReport(DeskEvent.Started("c1"), "book tickets"))
        notifier.record("p", DeskReport(DeskEvent.NeedsAnswer("c1", "what time train?", null), "book tickets"))
        notifier.record("p", DeskReport(DeskEvent.Progress("c1", "fill in the passenger"), "book tickets"))
        notifier.record("p", DeskReport(DeskEvent.Succeeded("c1", "booked"), "book tickets"))
        notifier.record("p", DeskReport(DeskEvent.Failed("c2", "no network"), "check the rate"))
        val rows = store.turns("p").map { it.outcome }
        assertEquals(2, rows.size)
        assertEquals("booked", rows[0])
        assertTrue(rows[1], rows[1].contains("check the rate") && rows[1].contains("no network"))
    }

    @Test fun closingNotesAreWrittenBack() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notices = mutableListOf<DeskNotice>()
        val notifier = DeskNotifier(store) { notices += it }
        notifier.record("p", DeskReport(DeskEvent.Cancelled("c1", "found results 3 house,prices not compared yet"), "compare prices"))
        notifier.record("p", DeskReport(DeskEvent.Failed("c2", "no network", "already signed in"), "book tickets"))
        val rows = store.turns("p").map { it.outcome }
        assertEquals("found results 3 house,prices not compared yet", rows[0])
        assertTrue(rows[1], rows[1].contains("no network") && rows[1].endsWith("\nalready signed in"))
        assertEquals(listOf("book tickets"), notices.map { it.title })
    }

    @Test fun notificationTextHasNoMarkdown() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notices = mutableListOf<DeskNotice>()
        DeskNotifier(store) { notices += it }
            .record("p", DeskReport(DeskEvent.Succeeded("c1", "the Android version number is **14**,meet `About phone`"), "check the Android version number"))
        val text = notices.single().text
        assertTrue(text, text.contains("the Android version number is 14,meet About phone"))
        assertFalse(text, text.contains("*") || text.contains("`"))
        assertTrue(store.turns("p").last().outcome.contains("**14**"))
    }

    @Test fun reportRowCarriesTheTasksLatestFiles() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        store.append("p", Turn("export bills and invoices", "OK", "desk", deskTasks = listOf("c1", "c2")),
            listOf(SharedFile("p.txt", 3, "Download/Ezer/p.txt", "content://p")))
        store.append("c1", Turn("export bills", "exported", "succeeded"), listOf(SharedFile("a.xlsx", 1, "Download/Ezer/a.xlsx", "content://x")))
        store.append("c2", Turn("export invoices", "no network", "failed"), listOf(SharedFile("b.pdf", 2, "Download/Ezer/b.pdf", "content://y")))
        val notifier = DeskNotifier(store) { }

        notifier.record("p", DeskReport(DeskEvent.Succeeded("c1", "exported"), "export bills"))
        assertEquals(listOf("a.xlsx"), store.records("p").last().second.map { it.name })
        assertEquals(store.records("c1").last().second, store.records("p").last().second)

        notifier.record("p", DeskReport(DeskEvent.Failed("c2", "no network"), "export invoices"))
        assertEquals(store.records("c2").last().second, store.records("p").last().second)
    }

    @Test fun reportRowHasNoFilesWhenTheLatestTurnExportedNone() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        store.append("c1", Turn("export bills", "exported", "succeeded"), listOf(SharedFile("a.xlsx", 1, "Download/Ezer/a.xlsx", "content://x")))
        store.append("c1", Turn("how many bills in total?", "12 pen", "succeeded"))
        DeskNotifier(store) { }.record("p", DeskReport(DeskEvent.Succeeded("c1", "12 pen"), "count bills"))
        val (turn, files) = store.records("p").last()
        assertEquals("12 pen", turn.outcome)
        assertTrue(files.toString(), files.isEmpty())
    }

    @Test fun reportRowCarriesTheTasksMiniApps() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val marks = listOf(MiniAppMark("ledger-3f9a", "ledger"), MiniAppMark("ledger-3f9a", "ledger", 3L))
        store.append("c1", Turn("make me a small expense tracking app", "made it", "succeeded", miniapps = marks))
        DeskNotifier(store) { }.record("p", DeskReport(DeskEvent.Succeeded("c1", "made it"), "make a small expense app"))
        assertEquals(marks, store.turns("p").last().miniapps)
    }

    @Test fun reportRowCarriesTheTasksPhotosAndVideos() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val photos = listOf(GeneratedPhoto("/workspace/out/image/poster.png", 1024, 1536))
        val videos = listOf(GeneratedVideo("/workspace/out/video/clip.mp4", 5000))
        store.append("c1", Turn("draw a poster then make a video", "made it", "succeeded", photos = photos, videos = videos))
        DeskNotifier(store) { }.record("p", DeskReport(DeskEvent.Succeeded("c1", "made it"), "make a poster"))
        store.append("c1", Turn("draw another", "drew another one", "succeeded", photos = listOf(GeneratedPhoto("/workspace/out/image/new.png"))))
        val report = store.turns("p").last()
        assertEquals(photos, report.photos)
        assertEquals(videos, report.videos)
    }
}
