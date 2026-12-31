package com.shlok.ezer.core.engine.frontdesk.oldtests

import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.talk.DeskTurn
import com.shlok.ezer.core.engine.frontdesk.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskTranscriptTest {
    private val asked = Turn("Compare three robot vacuums for me", "OK, I will look into it.", DeskTurn.STATUS, deskTasks = listOf("t1"), via = "Claude")
    private val report = Turn("", "Compared: the Roborock P10 fits best.", DeskTurn.REPORT_STATUS, deskTasks = listOf("t1"))
    private val typed = Turn("Check the prices again", "", DeskTurn.STATUS, note = "The model did not respond")

    private fun running(steps: Int) = DeskTaskView(
        "t2", "Check prices", DeskTaskPhase.Running, "Open Amazon", null,
        steps = (1..steps).map { DeskStep("Step $it", it.toLong()) },
    )

    @Test fun wholeConversationGolden() {
        val text = DeskTranscript.render(
            listOf(
                DeskTranscript.Row(asked),
                DeskTranscript.Row(report, listOf(DeskTranscript.Item("f1", "robot vacuum comparison.md", 18_432), DeskTranscript.Item("p1", "image.png", 2_400_000, "image"))),
                DeskTranscript.Row(typed),
            ),
            listOf(running(2)),
        )
        assertEquals(
            """
            User (via Claude): Compare three robot vacuums for me
            Ezer: OK, I will look into it.
              started task_id t1
            Ezer: Compared: the Roborock P10 fits best.
            [task_id t1]
              file f1: robot vacuum comparison.md (18 KB)
              image p1: image.png (2.3 MB)
            User: Check the prices again
            Ezer could not reply: The model did not respond

            In progress:
            - task_id t2 · Check prices · running · Step 1 → Step 2
            """.trimIndent(),
            text,
        )
    }

    @Test fun deskHistoryMarksWhereTheWordsCameFrom() {
        assertEquals("(via Claude) Compare three robot vacuums for me", DeskTranscript.user(asked))
        assertEquals("Check the prices again", DeskTranscript.user(typed))
        assertEquals("Compared: the Roborock P10 fits best.\n[task_id t1]", DeskTranscript.ezer(report))
    }

    @Test fun nothingNewAfterTheCursor() {
        val rows = listOf(DeskTranscript.Row(asked))
        val cursor = DeskFeed.cursor(rows, listOf(running(2)))
        val delta = DeskFeed.since(rows, listOf(running(2)), DeskFeed.Cursor.decode(cursor.encode()))
        assertEquals("", delta.text)
        assertFalse(delta.urgent)
    }

    @Test fun changingOnlyTheAvailableAnswersWakesTheCaller() {
        fun asking(options: List<String>) = running(2).copy(
            state = DeskTaskPhase.NeedsYou, need = DeskNeed("Which color?", options),
        )
        val original = asking(listOf("Black", "White"))
        val cursor = DeskFeed.Cursor.decode(DeskFeed.cursor(emptyList(), listOf(original)).encode())
        for (options in listOf(listOf("Black", "Blue"), listOf("White", "Black"), emptyList())) {
            val current = listOf(asking(options))
            val delta = DeskFeed.since(emptyList(), current, cursor)
            assertTrue(delta.urgent)
            assertEquals(DeskBoard.render(current), delta.text)
            assertEquals("", DeskFeed.since(emptyList(), current, delta.cursor).text)
        }
    }

    @Test fun newStepsAreListedWithoutWakingTheCaller() {
        val rows = listOf(DeskTranscript.Row(asked))
        val cursor = DeskFeed.cursor(rows, listOf(running(2)))
        val delta = DeskFeed.since(rows, listOf(running(4)), cursor)
        assertEquals("- task_id t2 · Check prices · new steps: Step 3 → Step 4", delta.text)
        assertFalse(delta.urgent)
    }

    @Test fun aReportOrAQuestionWakesTheCaller() {
        val rows = listOf(DeskTranscript.Row(asked))
        val cursor = DeskFeed.cursor(rows, listOf(running(2)))
        val reported = DeskFeed.since(rows + DeskTranscript.Row(report), emptyList(), cursor)
        assertTrue(reported.urgent)
        assertTrue(reported.text.startsWith("Ezer: Compared"))
        val asking = running(2).copy(state = DeskTaskPhase.NeedsYou, need = DeskNeed("Which color?", listOf("Black", "White")))
        val question = DeskFeed.since(rows, listOf(asking), cursor)
        assertTrue(question.urgent)
        assertEquals("- task_id t2 · Check prices · needs_you · Step 1 → Step 2 · waiting on the user for: Which color? (options: Black | White)", question.text)
    }

    @Test fun lateTurnBeforeAnAlreadyDeliveredReportIsNotSkipped() {
        val seen = DeskTranscript.Row(report)
        val cursor = DeskFeed.cursor(listOf(seen), emptyList())
        val incoming = DeskTranscript.Row(asked)
        val delta = DeskFeed.since(listOf(incoming, seen), emptyList(), DeskFeed.Cursor.decode(cursor.encode()))
        assertEquals(DeskTranscript.row(incoming), delta.text)
        assertTrue(delta.urgent)
        assertEquals("", DeskFeed.since(listOf(incoming, seen), emptyList(), delta.cursor).text)
    }

    @Test fun editingOrReplacingATurnWithoutChangingTheCountDeliversItsNewVersion() {
        val original = DeskTranscript.Row(asked.copy(runId = "one"))
        val cursor = DeskFeed.cursor(listOf(original), emptyList())
        for (turn in listOf(original.turn.copy(outcome = "Revised result"), original.turn.copy(runId = "two"))) {
            val row = DeskTranscript.Row(turn)
            assertEquals(DeskTranscript.row(row), DeskFeed.since(listOf(row), emptyList(), cursor).text)
        }
    }

    @Test fun identicalRowsWithoutRunIdsAreCountedSeparately() {
        val row = DeskTranscript.Row(asked)
        val cursor = DeskFeed.cursor(listOf(row), emptyList())
        assertEquals(DeskTranscript.row(row), DeskFeed.since(listOf(row, row), emptyList(), cursor).text)
    }

    @Test fun longConversationsBoundTheCursorAndResyncAfterOlderEdits() {
        val rows = (1..500).map { DeskTranscript.Row(asked.copy(runId = "run-$it")) }
        val encoded = DeskFeed.cursor(rows, emptyList()).encode()
        assertTrue(encoded.length < 1024)
        val cursor = DeskFeed.Cursor.decode(encoded)
        assertEquals("", DeskFeed.since(rows, emptyList(), cursor).text)
        val changed = listOf(DeskTranscript.Row(typed)) + rows.drop(1)
        assertTrue(DeskFeed.since(changed, emptyList(), cursor).text.startsWith("User: Check the prices again"))
    }

    private fun next(delta: DeskFeed.Delta, rows: List<DeskTranscript.Row>, views: List<DeskTaskView> = emptyList()) =
        DeskFeed.since(rows, views, DeskFeed.Cursor.decode(delta.cursor.encode()))

    @Test fun aLongConversationComesInPartsAlsoWhenItGrowsMeanwhile() {
        val rows = (1..2).map { DeskTranscript.Row(asked.copy(runId = "run-$it", outcome = "line\n".repeat(60_000))) }
        val first = DeskFeed.since(rows, listOf(running(2)), null)
        assertTrue(first.more && first.urgent)
        val grown = rows + DeskTranscript.Row(report)
        val second = next(first, grown, listOf(running(4)))
        assertFalse(second.more)
        assertTrue(second.urgent)
        assertEquals(DeskFeed.since(rows, emptyList(), null).text, first.text)
        assertEquals(grown.joinToString("\n", transform = DeskTranscript::row) + "\n" + DeskBoard.render(listOf(running(4))), first.text + second.text)
        assertEquals("", next(second, grown, listOf(running(4))).text)
    }

    @Test fun aPartIsNotContinuedAfterItsTextChanged() {
        val rows = listOf(DeskTranscript.Row(asked.copy(outcome = "x".repeat(600_000))))
        val first = DeskFeed.since(rows, emptyList(), null)
        val edited = listOf(DeskTranscript.Row(typed)) + rows
        assertTrue(next(first, edited).text.startsWith("User: Check the prices again"))
        assertEquals(DeskTranscript.row(DeskTranscript.Row(typed)), next(first, listOf(DeskTranscript.Row(typed))).text)
    }

    @Test fun aShortenedConversationStartsOver() {
        val rows = listOf(DeskTranscript.Row(asked), DeskTranscript.Row(report))
        val cursor = DeskFeed.cursor(rows, emptyList())
        val delta = DeskFeed.since(rows.take(1), emptyList(), cursor)
        assertEquals(DeskTranscript.row(DeskTranscript.Row(asked)), delta.text)
        assertEquals(1, delta.cursor.turns)
    }

    @Test fun unreadableCursorIsNoCursor() {
        assertNull(DeskFeed.Cursor.decode("not a cursor"))
        assertNull(DeskFeed.Cursor.decode(null))
    }

    @Test fun aReplyThatStoppedHalfwayKeepsTheReason() {
        val halfway = Turn("Open Settings", "OK, I will open it.", DeskTurn.STATUS, note = "Network connection failed", deskTasks = listOf("t1"), via = "Claude")
        assertEquals(
            """
            User (via Claude): Open Settings
            Ezer: OK, I will open it.
            Ezer could not finish its reply: Network connection failed
              started task_id t1
            """.trimIndent(),
            DeskTranscript.row(DeskTranscript.Row(halfway)),
        )
        assertEquals("User: Check the prices again\nEzer could not reply: The model did not respond", DeskTranscript.row(DeskTranscript.Row(typed)))
    }

    @Test fun theFeedCarriesTheReasonWhenAReplyStoppedHalfway() {
        val halfway = DeskTranscript.Row(Turn("Open Settings", "OK, I will open it.", DeskTurn.STATUS, note = "Network connection failed"))
        val delta = DeskFeed.since(listOf(halfway), emptyList(), null)
        assertTrue(delta.urgent)
        assertEquals("User: Open Settings\nEzer: OK, I will open it.\nEzer could not finish its reply: Network connection failed", delta.text)
    }
}
