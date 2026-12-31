package com.shlok.ezer.core.engine.export

import com.shlok.ezer.core.engine.agent.talk.AttachedPage
import com.shlok.ezer.core.engine.agent.talk.AttachmentLines
import com.shlok.ezer.core.engine.agent.talk.QuoteMessage
import com.shlok.ezer.core.engine.export.markdown.MarkdownExportBackend
import com.shlok.ezer.core.engine.screen.user.UserScreenMessage
import com.shlok.ezer.core.export.*
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ExportBuilderTest {
    private val everything = ExportContent(includeToolSteps = true, includeTimestamps = true, includeModel = true)
    private val run = ExportRunRecord("m1", 7L, listOf(ToolStep(1, "n", "phone_read", "{}", "ok", false, 5, "m2")))

    private fun answer(document: ExportDocument) = document.blocks.last() as ExportBlock.Answer
    private fun user(document: ExportDocument) = document.blocks.first() as ExportBlock.UserMessage
    private fun attached(vararg paths: String, text: String = "look") = AttachmentLines.compose(text, paths.map { it to "1 KB" })

    @Test fun everyStatusHasOneOutcomeAndIsToldOnce() {
        val note = "N"
        val expected = mapOf(
            ("succeeded" to "x") to (AnswerOutcome.Succeeded to "x"),
            ("desk" to "x") to (AnswerOutcome.Failed("N") to "x"),
            ("desk_report" to "x") to (AnswerOutcome.Succeeded to "x"),
            ("unverified" to "x") to (AnswerOutcome.Unverified("N", listOf("p")) to "x"),
            ("cancelled" to "Cancelled") to (AnswerOutcome.Cancelled(null) to ""),
            ("cancelled" to " ") to (AnswerOutcome.Cancelled(null) to ""),
            ("cancelled" to "half done") to (AnswerOutcome.Cancelled("half done") to ""),
            ("failed" to "why") to (AnswerOutcome.Failed("why") to ""),
            ("new_status" to "why") to (AnswerOutcome.Failed("why") to ""),
        )
        for ((given, wanted) in expected) {
            val answer = answer(build(FakeSource(listOf(turn(outcome = given.second, status = given.first).copy(note = note, unconfirmed = listOf("p"))))))
            assertEquals(given.toString(), wanted, answer.outcome to answer.markdown)
        }
        assertEquals(AnswerOutcome.Succeeded, answer(build(FakeSource(listOf(turn(status = "desk"))))).outcome)
    }

    @Test fun idsFollowTheIndexOfTheTurn() {
        val turns = listOf(turn(index = 4).copy(steers = listOf("a", "b")), turn(index = 2))
        assertEquals(listOf("u4", "m4-0", "m4-1", "r4", "u2", "r2"), build(FakeSource(turns)).blocks.map { it.id.value })
    }

    @Test fun onlyWhatIsSelectedIsReadAndLookedUp() {
        val source = FakeSource(listOf(turn(attached("/workspace/a.txt")).copy(runId = "r", files = listOf(ExportFileRef("f.txt", 1, AssetRequest.ContentUri("content://f"))))), run)
        val answerOnly = build(source, everything, selection = ExportSelection("c1", setOf(ExportIds.answer(0), ExportBlockId("r9")), false))
        assertEquals(listOf("r0"), answerOnly.blocks.map { it.id.value })
        assertEquals(listOf("f.txt"), answerOnly.assets.map { it.fileName })
        val none = build(source, everything, selection = ExportSelection("c1", emptySet(), false))
        assertEquals(0, none.blocks.size + none.assets.size + none.warnings.size)
    }

    @Test fun aMessageIsTakenApart() {
        val text = AttachedPage.compose(
            AttachedPage.Page("https://e.com/?token=abc", "T", "sel"),
            QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Ezer, "old"), UserScreenMessage.compose("s1", attached("/workspace/a.PNG", "/workspace/b.txt"))),
        )
        for (stored in listOf(text, text.replace("\n", "\r\n"), "\u2064" + text + "\u2062")) {
            val user = user(build(FakeSource(listOf(turn(stored)))))
            assertEquals("look", user.text)
            assertEquals(QuotedText(QuoteSource.Ezer, "old"), user.quote)
            assertEquals(PageRef("https://e.com/?token=***", "T", "sel"), user.page)
            assertEquals(listOf("a.PNG" to AssetKind.Image, "b.txt" to AssetKind.File), user.attachments.map { it.fileName to it.kind })
            assertEquals(listOf(AssetKind.UserScreen), user.screens.map { it.kind })
        }
        val off = build(FakeSource(listOf(turn(text))), ExportContent(includeAttachments = false, includeScreens = false))
        assertEquals("look", user(off).text)
        assertEquals(0, off.assets.size + off.warnings.size)
    }

    @Test fun aMessageDuringTheTaskKeepsItsPageAndQuote() {
        val text = AttachedPage.compose(AttachedPage.Page("https://e.com/?token=abc", "T", "sel"), QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Ezer, "old"), "do it"))
        val steer = build(FakeSource(listOf(turn().copy(steers = listOf(text, "b"), interruptedReplies = listOf("cut", ""), finishedReplies = listOf("f"))))).blocks
            .filterIsInstance<ExportBlock.SteerMessage>()
        assertEquals("From page: T (https://e.com/?token=***)\nsel\n\nQuoted: old\n\ndo it", steer[0].text)
        assertEquals(listOf("cut" to "f", null to null), steer.map { it.interruptedText to it.finishedText })
    }

    @Test fun theRunRecordIsReadOnlyWhenNeeded() {
        fun calls(content: ExportContent, turn: ExportTurnRecord) = FakeSource(listOf(turn), run).also { build(it, content) }.runCalls.size
        val turn = turn().copy(runId = "r")
        assertEquals(0, calls(ExportContent(), turn))
        assertEquals(1, calls(ExportContent(includeModel = true), turn))
        assertEquals(1, calls(ExportContent(includeTimestamps = true), turn))
        assertEquals("The turn has its own time", 0, calls(ExportContent(includeTimestamps = true), turn.copy(atMs = 3)))
        assertEquals(1, calls(everything, turn))
        for (id in listOf(null, "notice:1", "desk:1")) {
            val source = FakeSource(listOf(turn.copy(runId = id, atMs = 3)))
            assertEquals("$id", emptyList<ExportWarning>(), build(source, everything).warnings)
            assertEquals(0, source.runCalls.size)
        }
    }

    @Test fun timesComeFromTheTurnElseFromTheRun() {
        val old = build(FakeSource(listOf(turn().copy(runId = "r")), run), everything)
        assertEquals(null to 7L, user(old).atMs to answer(old).atMs)
        val none = build(FakeSource(listOf(turn(index = 3))), ExportContent(includeTimestamps = true))
        assertEquals(listOf(ExportWarning(ExportWarning.Code.TimestampUnknown, "turn 3")), none.warnings)
        val off = build(FakeSource(listOf(turn().copy(atMs = 5))))
        assertEquals(null to null, user(off).atMs to answer(off).atMs)
    }

    @Test fun aDeletedRunRecordIsOnlyANote() {
        val turn = turn().copy(runId = "r", atMs = 1)
        val document = build(FakeSource(listOf(turn)), everything)
        assertEquals(listOf(ExportWarning(ExportWarning.Code.RunRecordMissing, "turn 0")), document.warnings)
        assertEquals("Done", answer(document).markdown)
        assertEquals(emptyList<ExportWarning>(), build(FakeSource(listOf(turn)), ExportContent(includeModel = true)).warnings)
    }

    @Test fun whatIsSwitchedOffIsNowhere() {
        val document = build(FakeSource(listOf(turn().copy(runId = "r")), run), ExportContent(includeToolSteps = true))
        assertNull(answer(document).model)
        assertNull(answer(document).toolSteps.single().model)
        val model = build(FakeSource(listOf(turn().copy(runId = "r")), run), ExportContent(includeModel = true))
        assertEquals("m1" to emptyList<ToolStep>(), answer(model).model to answer(model).toolSteps)
    }

    @Test fun toolTextIsRedactedAndThenCut() {
        fun result(text: String) = answer(build(FakeSource(listOf(turn().copy(runId = "r")), ExportRunRecord("m", 1, listOf(ToolStep(1, null, "t", text, text, false, 0, null)))), everything)).toolSteps.single().let {
            assertEquals(it.argsJson, it.result)
            it.result!!
        }
        for (n in listOf(1999, 2000)) assertEquals("x".repeat(n), result("x".repeat(n)))
        assertEquals("x".repeat(2000) + " \u2026(truncated, original length 2001)", result("x".repeat(2001)))
        assertEquals("x".repeat(1999) + " \u2026(truncated, original length 2004)", result("x".repeat(1999) + "\ud83d\ude00abc"))
        val key = "sk-1234567890abcdefgh"
        assertFalse("sk-" in result("x ".repeat(995) + key + " y".repeat(100)))
    }

    @Test fun filesAreSharedAndNamedApart() {
        val text = attached("/workspace/a/x.txt", "/workspace/b/X.txt", "/workspace/a/x.txt")
        val source = FakeSource(listOf(turn(text).copy(steers = listOf(text))))
        val document = build(source)
        assertEquals(listOf("x.txt", "X (2).txt"), document.assets.map { it.fileName })
        assertEquals(listOf("asset-1", "asset-2"), document.assets.map { it.id })
        assertEquals("Each is looked up once", 2, source.resolved.size)
        assertEquals("screen-s1.jpg", build(FakeSource(listOf(turn(UserScreenMessage.compose("s1", ""))), nameless = true)).assets.single().fileName)
    }

    @Test fun aMissingFileIsOneNoteAndTheRestGoesOn() {
        val text = attached("/workspace/gone@example.com.txt", "/workspace/b.txt", "/workspace/gone@example.com.txt")
        val document = build(FakeSource(listOf(turn(text), turn(text, index = 1)), missing = { "gone" in it.toString() }), ExportContent(redaction = RedactionLevel.SecretsAndPii))
        assertEquals(listOf(ExportWarning(ExportWarning.Code.AssetMissing, "_.txt")), document.warnings)
        assertEquals(listOf("b.txt"), user(document).attachments.map { it.fileName })
    }

    @Test fun theTurnsAreAskedOnceAndABuilderCanBeUsedAgain() {
        val source = FakeSource(listOf(turn(attached("/workspace/a.txt"))))
        val builder = builder(source)
        val (first, second) = runBlocking { List(2) { builder.build("c1", "", ExportSelection("c1"), ExportContent()) } }
        assertEquals(first, second)
        assertEquals(2, source.turnCalls)
    }

    @Test fun errorsOfTheSourceArriveAndSoDoesCancelling() {
        for (error in listOf(IOException("x"), CancellationException("x"))) for (where in 0..2) {
            val source = object : ExportSource {
                override suspend fun turns(conversationId: String) = if (where == 0) throw error else listOf(turn(attached("/workspace/a.txt")).copy(runId = "r"))
                override suspend fun run(runId: String) = if (where == 1) throw error else null
                override suspend fun resolve(request: AssetRequest) = if (where == 2) throw error else null
            }
            try {
                build(source, everything)
                fail("no error")
            } catch (e: Exception) {
                assertEquals(error::class, e::class)
            }
        }
    }

    @Test fun reportsHaveNoEmptyHeadingAndNotesAreNotRepeated() {
        val turns = List(3) { turn("", index = it).copy(runId = "r", atMs = 1) }
        val text = written(build(FakeSource(turns), everything), MarkdownExportBackend())
        assertFalse(text, "## User" in text)
        assertEquals(text, 1, Regex("Run record no longer available").findAll(text).count())
        assertTrue(text, "Done" in text)
    }

    @Test fun nothingPrivateLeavesInAnyField() {
        val secrets = listOf("sk-1234567890abcdefgh", "alice@example.com", "98765 43210", "/sdcard/private.txt")
        val all = secrets.joinToString(" ; ")
        val page = AttachedPage.compose(AttachedPage.Page("https://e.com/${secrets[0]}/${secrets[1]}", all, all), QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.You, all), attached("/workspace/${secrets[0]}/${secrets[1]}.txt", "/workspace/gone ${secrets[2]}.txt", text = all)))
        for (status in listOf("succeeded", "unverified", "failed", "cancelled", "desk", "other")) {
            val turn = turn(page, all, status).copy(note = all, unconfirmed = listOf(all), runId = "r", steers = listOf(page), interruptedReplies = listOf(all), finishedReplies = listOf(all),
                files = listOf(ExportFileRef(all, 1, AssetRequest.ContentUri("content://x/${secrets[0]}/${secrets[1]}"))))
            val source = FakeSource(listOf(turn), ExportRunRecord(all, 1, listOf(ToolStep(1, all, all, all, all, true, 1, all))), missing = { "gone" in it.toString() })
            for (title in listOf("", all, page)) {
                val document = build(source, everything.copy(redaction = RedactionLevel.SecretsAndPii), title)
                val texts = listOf(MarkdownExportBackend(), com.shlok.ezer.core.engine.export.json.JsonExportBackend()).map { written(document, it) }
                for (text in texts + document.assets.map { it.fileName } + document.meta.title) for (secret in secrets + "/workspace" + "content://" + "example.com" + "43210") {
                    assertFalse("$status: $secret in\n$text", secret in text || secret.replace(" ", "%20") in text || secret.replace("@", "%40") in text)
                }
            }
        }
    }
}
