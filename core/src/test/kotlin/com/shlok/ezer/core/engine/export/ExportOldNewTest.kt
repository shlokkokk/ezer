package com.shlok.ezer.core.engine.export

import com.shlok.ezer.core.agent.AttachedPage
import com.shlok.ezer.core.agent.AttachmentLines
import com.shlok.ezer.core.agent.QuoteMessage
import com.shlok.ezer.core.export.*
import com.shlok.ezer.core.screen.user.UserScreenMessage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random
import com.shlok.ezer.core.export.ExportDocumentBuilder as OldBuilder
import com.shlok.ezer.core.export.ExportNames as OldNames
import com.shlok.ezer.core.export.ExportRedactor as OldRedactor
import com.shlok.ezer.core.export.json.JsonExportBackend as OldJson
import com.shlok.ezer.core.export.markdown.MarkdownExportBackend as OldMarkdown
import com.shlok.ezer.core.engine.export.ExportNames as NewNames
import com.shlok.ezer.core.engine.export.ExportRedactor as NewRedactor
import com.shlok.ezer.core.engine.export.json.JsonExportBackend as NewJson
import com.shlok.ezer.core.engine.export.markdown.MarkdownExportBackend as NewMarkdown

/** The old and the new part get the same input. What differs on purpose is listed here, one by one, and nothing else may differ. */
class ExportOldNewTest {
    private val words = listOf(
        "hello", "Rome", "- point", "1. first", "a*b", "`List<String>`", "<b>", "R&D", "AT&amp;T", "x_y", "\u05e9\u05dc\u05d5\u05dd", "\ud83d\ude00", "\n", "\n", "|", "#1", "sk-1234567890abcdefgh",
        "alice@example.com", "98765 43210", "+91 98765-43210", "(415) 555-0123", "12:30", "/sdcard/DCIM/a.jpg", "Bearer abcdefgh12345", "[x](https://a.b)", "2026-12-25", "3.14", "ghp_" + "a1".repeat(12),
    )

    private fun Random.words(most: Int): String = List(nextInt(1, most)) { words.random(this) }.joinToString(" ")
    private fun Random.maybe(text: () -> String): String? = if (nextBoolean()) text() else null

    private fun Random.message(turn: Int): String {
        var text = words(12)
        val files = List(nextInt(3)) { "/workspace/${nextInt(3)}/${listOf("a.txt", "b.PNG", "gone$turn-$it.txt", "alice@example.com").random(this)}" to "1 KB" }
        text = AttachmentLines.compose(text, files)
        if (nextInt(3) == 0) text = UserScreenMessage.compose("s${nextInt(4)}", text)
        return text
    }

    private fun Random.framed(text: String): String {
        val quoted = if (nextInt(3) > 0) text else QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.entries.random(this), words(5)), text)
        return if (nextInt(3) > 0) quoted else AttachedPage.compose(AttachedPage.Page("https://e.com/?token=abc&x=${nextInt()}", words(3), maybe { words(5) }), quoted)
    }

    private fun Random.turn(index: Int): ExportTurnRecord {
        val steers = List(nextInt(3)) { message(100 + index * 10 + it) }
        return ExportTurnRecord(
            index, framed(message(index)), words(20), listOf("succeeded", "unverified", "cancelled", "failed", "desk", "desk_report").random(this),
            note = maybe { words(4) }, unconfirmed = List(nextInt(3)) { words(3) }, runId = maybe { "r$index" }, atMs = if (nextBoolean()) nextLong(1_000_000_000_000) else null,
            steers = steers, interruptedReplies = List(nextInt(3)) { words(4) }, finishedReplies = List(nextInt(3)) { words(4) },
            files = List(nextInt(3)) { ExportFileRef("f$it.txt", 1, AssetRequest.ContentUri("content://$index/$it")) },
        )
    }

    private fun Random.content() = ExportContent(nextBoolean(), nextBoolean(), nextBoolean(), nextBoolean(), nextBoolean(), RedactionLevel.entries.random(this))

    private fun Random.selection(turns: List<ExportTurnRecord>): ExportSelection {
        if (nextInt(3) > 0) return ExportSelection("c1")
        val ids = turns.flatMap { listOf(ExportIds.user(it.index), ExportIds.answer(it.index), ExportIds.steer(it.index, 0)) }
        return ExportSelection("c1", ids.filter { nextBoolean() }.toSet(), false)
    }

    private fun old(source: ExportSource, title: String, selection: ExportSelection, content: ExportContent) =
        runBlocking { OldBuilder(source, ExportLabels.English, "1.0", "en") { 1_766_564_000_000 }.build("c1", title, selection, content) }

    /** Free in the layout: empty lines, the `>` of a further line, a backslash that shows nothing, who was quoted, and a note that is there twice. Each has its own test. */
    private fun layout(markdown: String) = markdown.replace(Regex("""\*\*Quoted \((?:User|Ezer)\):\*\*"""), "**Quoted:**")
        .lines().map { it.removePrefix(">").trim().replace(Regex("""\\([.)+=\-])"""), "$1") }.filter { it.isNotEmpty() }
        .let { lines -> lines.lastIndexOf("Warnings:").let { if (it < 0) lines else lines.take(it) + lines.drop(it).distinct() } }

    @Test fun ordinaryChatsAreTheSameInEveryFormat() {
        val random = Random(20261225)
        repeat(600) { round ->
            val turns = List(random.nextInt(4)) { random.turn(it) }
            val run = if (random.nextInt(4) == 0) null else ExportRunRecord("m1", 9, List(random.nextInt(3)) { ToolStep(it, random.maybe { random.words(3) }, random.maybe { "phone_read" }, random.maybe { random.words(400) }, random.maybe { random.words(400) }, random.nextBoolean(), random.nextLong(3), "m2") })
            val content = random.content()
            val selection = random.selection(turns)
            val title = if (random.nextBoolean()) "" else random.words(4)
            fun source() = FakeSource(turns, run, missing = { "gone" in it.toString() })
            val before = old(source(), title, selection, content).let { it.copy(meta = it.meta.copy(title = it.meta.title.trim())) }
            val now = build(source(), content, title, selection)
            assertEquals("$round", before, now)
            assertEquals("$round", written(before, OldJson()), written(now, NewJson()))
            assertEquals("$round", layout(written(before, OldMarkdown())), layout(written(now, NewMarkdown())))
        }
    }

    @Test fun ordinaryTextIsHiddenTheSameWay() {
        val random = Random(1)
        repeat(3_000) {
            val text = random.words(12)
            for (level in RedactionLevel.entries) assertEquals(text, OldRedactor.apply(text, level), NewRedactor.apply(text, level))
        }
    }

    /**
     * [tidy] is [before] without a dot or space in front, and for folders without doubled spaces, see [untidyNamesAreGoneNow]. These took
     * places of the limit, so a name that was cut can now be longer by as much. Every name that was tidy before has to be the same.
     */
    private fun assertSameName(name: String, before: String, tidy: String, now: String) {
        if (tidy == before) return assertEquals(name, before, now)
        assertTrue("$name: $before, $now", now.startsWith(OldNames.safeFileName(tidy)) && now.length <= before.length)
    }

    @Test fun untidyNamesAreGoneNow() {
        for ((name, before, now) in listOf(Triple(".. .pdf", " .pdf", "pdf"), Triple(" . a.txt", " a.txt", "a.txt"))) {
            assertEquals(before to now, OldNames.safeFileName(name) to NewNames.safeFileName(name))
        }
        assertEquals("a b" to "a  b", NewNames.folder("a \u202E b", "chat") to OldNames.folder("a \u202E b", "chat"))
    }

    @Test fun namesAreTheSame() {
        val random = Random(2)
        val parts = listOf("a", "B", ".", ".", " ", "/", "\\", "\u202E", "\u0000", "\n", "\u0939\u093f", "\ud83d\ude00", "CON", ":", "*", "?", ".txt", ".pdf", "\u4e2d", "x".repeat(70), "\u4e2d".repeat(50), "(2)")
        repeat(5_000) {
            val name = buildString { repeat(random.nextInt(10)) { append(parts.random(random)) } }
            val (file, folder) = OldNames.safeFileName(name) to OldNames.folder(name, "chat")
            assertSameName(name, file, file.trimStart('.', ' '), NewNames.safeFileName(name))
            assertSameName(name, folder, folder.trimStart('.', ' ').replace(Regex(" +"), " "), NewNames.folder(name, "chat"))
            assertEquals(name, OldNames.fit(name), NewNames.fit(name))
            assertEquals(name, runCatching { OldNames.entryPath(name) }.isSuccess, runCatching { NewNames.entryPath(name) }.isSuccess)
            val safe = NewNames.safeFileName(name)
            val (before, now) = List(2) { mutableSetOf<String>() }
            for (next in listOf(safe, safe, safe.uppercase(), safe)) assertEquals(name, OldNames.unique(next, before), NewNames.unique(next, now))
        }
    }

    /** Before and now, for every difference on purpose. If the old part changes here, the entry has to go. */
    @Test fun moreIsHiddenNow() {
        val key = "a1B2".repeat(3)
        val secrets = mapOf(
            "AKIA1234567890ABCDEF" to "***", "xoxb-123456789012-abc" to "***", "eyJhbGciOiJI.eyJzdWIiOiIx.abcdefgh12" to "***", "password: hunter2" to "password: ***", "bearer $key" to "bearer ***",
            "https://me:hunter2@a.b" to "https://***@a.b", "-----BEGIN PRIVATE KEY-----\nabc\n-----END PRIVATE KEY-----" to "***", "key_sk-1234567890abcdefgh" to "key_***",
        )
        val personal = mapOf(
            "+1.415.555.0123" to "***", "022 2345 6789" to "***", "07911 123456" to "***", "4111 1111 1111 1111" to "***", "a%40b.com" to "***", "m\u00fcller@example.de" to "***",
            "/data/data/com.x/a" to "***", "/sdcard/My Files/a.txt" to "***", "/storage/emulated/0" to "***", "\u096f\u096e\u096d\u096c\u096b\u096a\u0969\u0968\u0967\u0966" to "***",
        )
        for ((level, texts) in listOf(RedactionLevel.Secrets to secrets, RedactionLevel.SecretsAndPii to personal)) for ((text, now) in texts) {
            assertEquals(text, now, NewRedactor.apply(text, level))
            assertNotEquals("No longer a difference: $text", now, OldRedactor.apply(text, level))
        }
    }

    private class Difference(val what: String, val turn: ExportTurnRecord, val run: ExportRunRecord? = null, val content: ExportContent = ExportContent(), val seen: (ExportDocument, String) -> Any?, val before: Any?, val now: Any?)

    @Test fun nothingTheOldPartHidIsVisibleNow() {
        val alphabets = listOf(
            listOf("a", "b", "Z", "1", "_", ".", ".", "-", "%", "+", "@", "@", " ", "\u00e9", ".com", "co", "\n", "%40"),
            listOf("9", "98765", "43210", "415", "555", "0123", "2345", "6789", "1", "0", "91", "+", "(", ")", ") ", " ", " ", "-", "-", ".", "\n", "a", "13812345678", "9876543210"),
            listOf("sk-", "ghp_", "AIza", "AQ.", "Bearer ", "bearer ", "a1B2c3D4e5F6g7H8i9J0", "-", "_", ".", " ", "\"", "\u4e2d", "password", ":", "=", "/sdcard/", "/storage/emulated/0/", "/data/user/0/", "My Files", "'", "<"),
        )
        val random = Random(11)
        val left = mutableListOf<String>()
        for (alphabet in alphabets) repeat(60_000) {
            val text = buildString { repeat(random.nextInt(1, 16)) { append(alphabet.random(random)) } }
            for (level in RedactionLevel.entries) {
                val now = NewRedactor.apply(text, level)
                val again = OldRedactor.apply(now, level)
                if (again != now) left += "$level <$text> -> <$now> -> <$again>"
            }
        }
        assertTrue("${left.size}:\n" + left.sortedBy { it.length }.take(25).joinToString("\n"), left.isEmpty())
    }

    @Test fun documentsDifferOnlyInTheseWays() {
        val all = ExportContent(true, true, true, true, true)
        val page = AttachedPage.compose(AttachedPage.Page("https://e.com/a\\", "T"), "go")
        fun answer(d: ExportDocument) = d.blocks.last() as ExportBlock.Answer
        val differences = listOf(
            Difference("an unknown status told its reason twice", turn(outcome = "why", status = "new"), seen = { d, _ -> answer(d).markdown }, before = "why", now = ""),
            Difference("a notification never had a run record", turn().copy(runId = "notice:1", atMs = 1), content = all, seen = { d, _ -> d.warnings.size }, before = 1, now = 0),
            Difference("a report had an empty user heading", turn(""), seen = { _, m -> "## User" in m }, before = true, now = false),
            Difference("a page in a message during the task was dropped", turn().copy(steers = listOf(page)), seen = { d, _ -> (d.blocks[1] as ExportBlock.SteerMessage).text }, before = "go", now = "From page: T (https://e.com/a\\)\n\ngo"),
            Difference("a file missing twice was told twice", turn(AttachmentLines.compose("x", List(2) { "/workspace/gone" to "1 KB" })), seen = { d, _ -> d.warnings.size }, before = 2, now = 1),
            Difference("two missing files had one name", turn(AttachmentLines.compose("x", listOf("/workspace/gone/a" to "1 KB", "/workspace/gone/b/a" to "1 KB"))), seen = { d, _ -> d.warnings.map { it.detail } }, before = listOf("a", "a"), now = listOf("a", "a (2)")),
            Difference("a masked name lost its ending", turn(AttachmentLines.compose("x", listOf("/workspace/alice@example.com.pdf" to "1 KB"))), content = ExportContent(redaction = RedactionLevel.SecretsAndPii), seen = { d, _ -> d.assets.single().fileName }, before = "_", now = "_.pdf"),
            Difference("a further line of a reason left the quote", turn(outcome = "why\n\nmore", status = "failed"), seen = { _, m -> "\n> more" in m }, before = false, now = true),
            Difference("a backslash at the end broke the link of a page", turn(page), seen = { _, m -> "<https://e.com/a%5C>" in m }, before = false, now = true),
            Difference("nobody could see who was quoted", turn(QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Ezer, "q"), "x")), seen = { _, m -> "Quoted (Ezer)" in m }, before = false, now = true),
        )
        for (d in differences) {
            fun source() = FakeSource(listOf(d.turn), d.run, missing = { "gone" in it.toString() })
            val before = old(source(), "t", ExportSelection("c1"), d.content)
            val now = build(source(), d.content, "t")
            assertEquals("before: ${d.what}", d.before, d.seen(before, written(before, OldMarkdown())))
            assertEquals("now: ${d.what}", d.now, d.seen(now, written(now, NewMarkdown())))
        }
    }

    @Test fun theRunRecordIsNoLongerReadForATimeThatIsKnown() {
        val content = ExportContent(includeTimestamps = true)
        val turns = listOf(turn().copy(runId = "r", atMs = 5))
        val (before, now) = List(2) { FakeSource(turns) }
        assertEquals(old(before, "t", ExportSelection("c1"), content), build(now, content, "t"))
        assertEquals(1 to 0, before.runCalls.size to now.runCalls.size)
    }

    @Test fun aFileThatWasNotCopiedHasNoLinkNow() {
        val document = build(FakeSource(listOf(turn(AttachmentLines.compose("x", listOf("/workspace/a.txt" to "1 KB"))))))
            .let { it.copy(warnings = listOf(ExportWarning(ExportWarning.Code.AssetTooLarge, "a.txt"))) }
        for ((old, new) in listOf(OldJson() to NewJson(), OldMarkdown() to NewMarkdown())) {
            assertEquals(true to false, ("assets/a.txt" in written(document, old)) to ("assets/a.txt" in written(document, new)))
        }
    }

    @Test fun joinersInNamesStayNow() {
        val name = "\u0645\u06cc\u200c\u062e\u0648\u0627\u0647\u0645.txt"
        assertEquals(name.replace("\u200c", "") to name, OldNames.safeFileName(name) to NewNames.safeFileName(name))
    }
}
