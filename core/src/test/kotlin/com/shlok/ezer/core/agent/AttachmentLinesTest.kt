package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.talk.AttachmentLines
import org.junit.Assert.assertEquals
import org.junit.Test

class AttachmentLinesTest {
    @Test fun composeWritesWhatParseReads() {
        val files = listOf("/workspace/inbox/a.png" to "3 KB", "/workspace/inbox/b.docx" to "1.0 MB")
        val text = AttachmentLines.compose("Look it up", files)
        assertEquals("Look it up\nAttachment: /workspace/inbox/a.png (3 KB)\nAttachment: /workspace/inbox/b.docx (1.0 MB)", text)
        assertEquals(AttachmentLines.Parsed(files, "Look it up"), AttachmentLines.parse(text))
        assertEquals("Attachment: /workspace/inbox/a.png (3 KB)", AttachmentLines.compose("", listOf("/workspace/inbox/a.png" to "3 KB")))
    }

    @Test fun oldMessagesParseTheSameWay() {
        assertEquals(
            AttachmentLines.Parsed(listOf("/workspace/inbox/report (1).csv" to "2 KB", "/workspace/inbox/x" to "512 B"), ""),
            AttachmentLines.parse("Attachment:/workspace/inbox/report (1).csv (2 KB)\nAttachment:/workspace/inbox/x (512 B)"),
        )
    }

    @Test fun linesThatOnlyLookLikeAttachmentsStayInTheWords() {
        for (t in listOf("Attachment: /etc/passwd (1 KB)", "Attachment:/workspace/inbox/a.pdf", "Attachment:/workspace/inbox/a.pdf (huge)", "Look at the attachment: /workspace/inbox/a.pdf (1 KB)")) {
            assertEquals(t, AttachmentLines.Parsed(emptyList(), t), AttachmentLines.parse(t))
        }
        assertEquals(AttachmentLines.Parsed(emptyList(), "An ordinary sentence"), AttachmentLines.parse("  An ordinary sentence "))
    }

    @Test fun sizeLabelNeverShows1024Kb() {
        assertEquals("1023 KB", AttachmentLines.sizeLabel(1_048_063))
        assertEquals("1.0 MB", AttachmentLines.sizeLabel(1_048_064))
        assertEquals("1.0 MB", AttachmentLines.sizeLabel(1_048_500))
        assertEquals("1.0 MB", AttachmentLines.sizeLabel(1_048_575))
        assertEquals("1.0 MB", AttachmentLines.sizeLabel(1_048_576))
        assertEquals("1023 B", AttachmentLines.sizeLabel(1023))
        assertEquals("1 KB", AttachmentLines.sizeLabel(1024))
    }
}
