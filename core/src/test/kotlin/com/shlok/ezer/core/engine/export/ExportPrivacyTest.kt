package com.shlok.ezer.core.engine.export

import com.shlok.ezer.core.engine.agent.talk.AttachedPage
import com.shlok.ezer.core.engine.agent.talk.AttachmentLines
import com.shlok.ezer.core.engine.agent.talk.DeskTurn
import com.shlok.ezer.core.engine.export.json.JsonExportBackend
import com.shlok.ezer.core.engine.export.markdown.MarkdownExportBackend
import com.shlok.ezer.core.engine.screen.user.UserScreenMessage
import com.shlok.ezer.core.export.*
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportPrivacyTest {
    private val key = "sk-1234567890abcdefgh"

    private class Source(
        private val turns: List<ExportTurnRecord>,
        private val steps: List<ToolStep> = emptyList(),
        private val model: String = "gpt-test",
    ) : ExportSource, ExportAssetReader {
        override suspend fun turns(conversationId: String) = turns
        override suspend fun run(runId: String) = ExportRunRecord(model, 1L, steps)
        override suspend fun resolve(request: AssetRequest) = ExportAsset(
            "", AssetKind.File,
            when (request) {
                is AssetRequest.Workspace -> request.path.substringAfterLast('/')
                is AssetRequest.UserScreen -> "screen-${request.screenId}.jpg"
                is AssetRequest.ContentUri -> ""
            },
            "text/plain", 1, request,
        )
        override suspend fun open(asset: ExportAsset): InputStream = ByteArrayInputStream(ByteArray(0))
    }

    private fun turn(text: String = "hi", files: List<ExportFileRef> = emptyList(), status: String = "succeeded", outcome: String = "Done", note: String? = null, index: Int = 0) =
        ExportTurnRecord(index, text, outcome, status, note = note, runId = "r", atMs = 1L, files = files)

    private fun build(source: Source, title: String = "Title", content: ExportContent = ExportContent()) =
        runBlocking { ExportDocumentBuilder(source, ExportLabels.English, "test", "en") { 1L }.build("c1", title, ExportSelection("c1"), content) }

    private fun written(document: ExportDocument, backend: ExportBackend): String = runBlocking {
        val root = kotlin.io.path.createTempDirectory().toFile()
        try {
            backend.render(document, Source(emptyList()), DirectoryExportSink(root)) {}
            File(root, "document.${backend.extension}").readText()
        } finally {
            root.deleteRecursively()
        }
    }

    private fun json(document: ExportDocument): String = written(document, JsonExportBackend())
    private fun markdown(document: ExportDocument): String = written(document, MarkdownExportBackend())

    @Test fun assetIdsTellNothingAndStillFit() {
        val paths = listOf("/workspace/inbox/alice@example.com.pdf", "/workspace/$key/plain.txt")
        val link = "content://files/bob@example.com/$key"
        val text = UserScreenMessage.compose("s1", AttachmentLines.compose("look", paths.map { it to "1 KB" }))
        val source = Source(listOf(turn(text, listOf(ExportFileRef("a.txt", 1, AssetRequest.ContentUri(link)))), turn(text, index = 1)))
        for (level in RedactionLevel.entries) {
            val document = build(source, content = ExportContent(redaction = level))
            val text = json(document)
            for (hidden in listOf(key, "/workspace", "content://")) assertFalse("$level $hidden\n$text", hidden in text)
            if (level == RedactionLevel.SecretsAndPii) assertFalse(text, "@example.com" in text)

            val root = Json.parseToJsonElement(text).jsonObject
            val listed = root.getValue("assets").jsonArray.map { it.jsonObject }
            assertEquals(4, listed.map { it.getValue("id") }.distinct().size)
            val used = root.getValue("blocks").jsonArray.flatMap { b ->
                listOf("attachments", "screens", "files").flatMap { b.jsonObject[it]?.jsonArray.orEmpty() }.map { it.jsonObject }
            }
            assertEquals(7, used.size)
            assertTrue(used.all { it in listed })
            assertEquals("The same chat gives the same ids", text, json(build(source, content = ExportContent(redaction = level))))
        }
    }

    @Test fun aKeyIsHiddenBeforeTheTitleIsCut() {
        val title = build(Source(listOf(turn("w".repeat(66) + " " + key))), title = " ").meta.title
        assertFalse(title, "sk-" in title)
        val emoji = build(Source(listOf(turn("w".repeat(79) + "\uD83D\uDE00 more"))), title = "").meta.title
        assertEquals("w".repeat(79), emoji)
    }

    @Test fun theTitleHoldsOnlyWhatTheUserWrote() {
        val page = AttachedPage.compose(AttachedPage.Page("https://example.com/cb?token=abc123", "Page", "sel"), "Compare these")
        val raw = AttachmentLines.compose(UserScreenMessage.compose("s1", page), listOf("/workspace/inbox/secret plan.pdf" to "1 KB"))
        // "Export all" hands over the first message itself when a chat has no title.
        for (title in listOf("", page, AttachmentLines.compose(page, listOf("/workspace/inbox/secret plan.pdf" to "1 KB")))) {
            assertEquals("Compare these", build(Source(listOf(turn(page))), title = title).meta.title)
        }
        assertFalse("[[screen" in build(Source(listOf(turn(UserScreenMessage.compose("s1", "hello")))), title = "").meta.title)
        assertFalse("/workspace" in build(Source(listOf(turn(raw))), title = "").meta.title)
        assertEquals("Ezer", build(Source(listOf(turn(UserScreenMessage.compose("s1", "")))), title = "").meta.title)
        assertEquals("Ezer", build(Source(emptyList()), title = "").meta.title)
        assertEquals("Trip: day 1", build(Source(emptyList()), title = " Trip: day 1 ").meta.title)
    }

    @Test fun toolStepsKeepTheModelOnlyWhenItIsWanted() {
        val source = Source(listOf(turn()), listOf(ToolStep(1, null, "phone_read", null, null, false, 0, "secret-model")), "secret-model")
        val off = json(build(source, content = ExportContent(includeToolSteps = true)))
        assertFalse(off, "secret-model" in off)
        val step = Json.parseToJsonElement(off).jsonObject.getValue("blocks").jsonArray.last().jsonObject.getValue("toolSteps").jsonArray.single() as JsonObject
        assertEquals("The field stays", JsonNull, step["model"])
        val on = build(source, content = ExportContent(includeToolSteps = true, includeModel = true)).blocks.last() as ExportBlock.Answer
        assertEquals("secret-model", on.toolSteps.single().model)
    }

    @Test fun toolAndModelNamesAreRedacted() {
        val source = Source(listOf(turn()), listOf(ToolStep(1, null, "web_open $key", null, null, false, 0, "m $key")), "m $key")
        val document = build(source, content = ExportContent(includeToolSteps = true, includeModel = true))
        for (text in listOf(json(document), markdown(document))) assertFalse(text, key in text)
    }

    @Test fun cleaningANameDoesNotBringASecretBack() {
        val split = "sk-12345678\u200B90abcdefgh"
        for (path in listOf("/workspace/inbox/$split.txt", "/workspace/inbox/alice\u200B@example.com.txt")) {
            val name = build(Source(listOf(turn(AttachmentLines.compose("x", listOf(path to "1 KB"))))), content = ExportContent(redaction = RedactionLevel.SecretsAndPii)).assets.single().fileName
            assertFalse(name, key in name || "@" in name)
        }
    }

    @Test fun aFailedDeskTurnIsNoSuccess() {
        val document = build(Source(listOf(turn(status = DeskTurn.STATUS, outcome = "", note = "No network, key $key"))))
        val answer = document.blocks.last() as ExportBlock.Answer
        assertEquals(AnswerOutcome.Failed("No network, key ***"), answer.outcome)
        assertTrue(markdown(document).contains("> Not done: No network"))
        val spoken = build(Source(listOf(turn(status = DeskTurn.STATUS, outcome = "I will look", note = "No network")))).blocks.last() as ExportBlock.Answer
        assertEquals(AnswerOutcome.Failed("No network") to "I will look", spoken.outcome to spoken.markdown)
    }

    @Test fun deskTurnsWithoutAFailureStaySuccesses() {
        for (t in listOf(turn(status = DeskTurn.STATUS), turn(status = DeskTurn.REPORT_STATUS, note = "kept"))) {
            val answer = build(Source(listOf(t))).blocks.last() as ExportBlock.Answer
            assertEquals(AnswerOutcome.Succeeded to "Done", answer.outcome to answer.markdown)
        }
    }
}
