package com.shlok.ezer.chat.ui

import com.shlok.ezer.chat.ChatReduce
import com.shlok.ezer.chat.DeskReports
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.core.agent.GeneratedPhoto
import com.shlok.ezer.core.agent.GeneratedVideo
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.talk.DeskTurn
import com.shlok.ezer.core.miniapp.MiniAppMark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatReduceDeskReportTest {
    @Test fun deskReportRowRendersAsAReply() {
        val exchange = ChatReduce.fromTurn(Turn(userText = "", outcome = "book tickets: all set: early tomorrow 8 o'clock", status = DeskReports.STATUS))
        val status = exchange.status
        assertTrue("desk_report must not show as failed: $status", status is ExchangeStatus.Done)
        assertEquals("book tickets: all set: early tomorrow 8 o'clock", (status as ExchangeStatus.Done).answer)
        assertEquals("", exchange.goal)
        assertEquals("book tickets: all set: early tomorrow 8 o'clock", exchange.deskReply)
    }

    
    @Test fun deskReportRowKeepsItsMiniApps() {
        val marks = listOf(MiniAppMark("ledger-3f9a", "ledger"), MiniAppMark("ledger-3f9a", "ledger", batch = 3))
        val ex = ChatReduce.fromTurn(Turn(userText = "", outcome = "all noted", status = DeskReports.STATUS, miniapps = marks))
        assertEquals(marks, ex.miniapps)
        assertEquals(listOf("r0", "ma0"), chatItemKeys(listOf(ex), kept = null, phoneSetupRow = null, hasBlocked = false))
        val task = ChatReduce.fromTurn(Turn("lunch 35", "all noted", "succeeded", runId = "r1", miniapps = marks))
        assertEquals(listOf("u0", "s0", "r0", "ma0"), chatItemKeys(listOf(task), kept = null, phoneSetupRow = null, hasBlocked = false))
    }

    
    @Test fun deskReportRowKeepsItsPhotosAndVideos() {
        val photos = listOf(GeneratedPhoto("/workspace/out/image/a.png"), GeneratedPhoto("/workspace/out/image/b.png"))
        val videos = listOf(GeneratedVideo("/workspace/out/video/c.mp4"))
        val ex = ChatReduce.fromTurn(Turn("", "poster ready", DeskReports.STATUS, deskTasks = listOf("c1"), photos = photos, videos = videos))
        assertEquals(photos, ex.deskPhotos)
        assertEquals(videos, ex.deskVideos)
        assertEquals(listOf("r0", "p0", "vi0"), chatItemKeys(listOf(ex), kept = null, phoneSetupRow = null, hasBlocked = false))
        val cited = ChatReduce.fromTurn(Turn("", "![poster](/workspace/out/image/a.png) [video](/workspace/out/video/c.mp4)", DeskReports.STATUS,
            deskTasks = listOf("c1"), photos = photos, videos = videos))
        assertEquals(listOf(photos[1]), cited.deskPhotos)
        assertEquals(listOf("r0", "p0"), chatItemKeys(listOf(cited), kept = null, phoneSetupRow = null, hasBlocked = false))
        val task = ChatReduce.fromTurn(Turn("draw a poster", "ready", "succeeded", runId = "r1", photos = photos, videos = videos))
        assertEquals(listOf("u0", "s0", "r0", "p0", "vi0"), chatItemKeys(listOf(task), kept = null, phoneSetupRow = null, hasBlocked = false))
    }

    @Test fun deskTurnRestoresBubbleReplyAndCards() {
        val ex = ChatReduce.fromTurn(Turn("book Japanese food for me,then check the exchange rate", "good,both handed off to later.", DeskTurn.STATUS, runId = "desk:1",
            deskTasks = listOf("c1", "c2")))
        assertEquals("book Japanese food for me,then check the exchange rate", ex.goal)
        assertEquals("good,both handed off to later.", ex.deskReply)
        assertEquals(listOf("c1", "c2"), ex.deskTasks)
        assertTrue(ex.status is ExchangeStatus.Done)
        assertEquals("desk:1", ex.runId)
        assertEquals(null, ex.recordedRun)
    }

    @Test fun restoredDeskRowsKeepOrderAndNoEmptyDoneBubble() {
        val turns = listOf(
            Turn("book Japanese food for me", "good,I will have the background book it.", DeskTurn.STATUS, runId = "desk:1", deskTasks = listOf("c1")),
            Turn("also check the exchange rate", "", DeskTurn.STATUS, deskTasks = listOf("c2")),
            Turn("", "book Japanese food:all set", DeskTurn.REPORT_STATUS, deskTasks = listOf("c1")),
            Turn("thank you", "you are welcome.", DeskTurn.STATUS, runId = "desk:3"),
        )
        val exchanges = turns.map(ChatReduce::fromTurn)
        assertEquals(listOf("good,I will have the background book it.", "", "book Japanese food:all set", "you are welcome."), exchanges.map { it.deskReply })
        assertTrue(exchanges.all { it.status is ExchangeStatus.Done })
        assertTrue(deskReplyShown(exchanges[0]))
        assertTrue(!deskReplyShown(exchanges[1]))
        assertEquals(emptyList<String>(), exchanges[2].deskCards)
        assertEquals("c1", exchanges[2].deskRef)
        assertEquals(
            listOf("u0", "r0", "u1", "r1", "r2", "u3", "r3"),
            chatItemKeys(exchanges, kept = null, phoneSetupRow = null, hasBlocked = false),
        )
    }
}
