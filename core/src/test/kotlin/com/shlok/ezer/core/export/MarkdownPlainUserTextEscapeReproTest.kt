package com.shlok.ezer.core.export

import com.shlok.ezer.core.export.markdown.MarkdownExportBackend
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream

class MarkdownPlainUserTextEscapeReproTest {
    @Test fun userLiteralListMarkersStrikethroughAndSetextSurviveEscaped() = kotlinx.coroutines.runBlocking {
        val userText = "- Meeting at 9 AM\n+ Backup time\n1. First item\n2) Second item\n~~Struck text~~\nHeading line\n===\n  - Indented list\n  1. Indented ordered\n   ===\n  \n- List after blank line"
        val document = ExportDocument(
            meta = ExportMeta("c1", "Title", 1_000L, "test", "en"),
            blocks = listOf(
                ExportBlock.UserMessage(ExportIds.user(0), userText, null, null, emptyList(), emptyList(), null),
            ),
            assets = emptyList(),
        )
        val root = kotlin.io.path.createTempDirectory().toFile()
        try {
            MarkdownExportBackend().render(document, Reader, DirectoryExportSink(root)) {}
            val text = File(root, "document.md").readText()
            assertTrue("User text should appear in the exported file", text.contains("Meeting at 9 AM"))
            val lines = text.lines()
            assertTrue("Leading - should be escaped as \\-, got: $lines", lines.any { it == "\\- Meeting at 9 AM" })
            assertTrue("Leading + should be escaped as \\+", lines.any { it == "\\+ Backup time" })
            assertTrue("Leading 1. should escape the period", lines.any { it == "1\\. First item" })
            assertTrue("Leading 2) should escape the parenthesis", lines.any { it == "2\\) Second item" })
            assertTrue("Paired ~~ should be escaped as \\~\\~", lines.any { it == "\\~\\~Struck text\\~\\~" })
            assertTrue("A whole === line (setext underline) should be escaped", lines.any { it == "\\===" })
            assertFalse("Leading - should not stay as an unordered list", lines.any { it.startsWith("- Meeting") })
            assertFalse("Leading + should not stay as an unordered list", lines.any { it.startsWith("+ Backup") })
            assertFalse("N. lines should not stay as an ordered list", lines.any { it == "1. First item" })
            assertFalse("N) lines should not stay as an ordered list", lines.any { it == "2) Second item" })
            assertFalse("~~ should not be kept as is", lines.any { it == "~~Struck text~~" })
            assertFalse("=== should not be kept as is", lines.any { it == "===" })
            assertTrue("- indented by 1-3 spaces should also be escaped", lines.any { it == "  \\- Indented list" })
            assertTrue("N. indented by 1-3 spaces should also be escaped", lines.any { it == "  1\\. Indented ordered" })
            assertTrue("=== indented by 1-3 spaces should also be escaped", lines.any { it == "   \\===" })
            assertTrue("A new line start is still recognized after an indented blank line", lines.any { it == "\\- List after blank line" })
        } finally {
            root.deleteRecursively()
        }
    }

    private object Reader : ExportAssetReader {
        override suspend fun open(asset: ExportAsset): InputStream = ByteArrayInputStream(ByteArray(0))
    }
}
