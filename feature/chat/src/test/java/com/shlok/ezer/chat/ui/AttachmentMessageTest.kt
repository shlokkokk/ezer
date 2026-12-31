package com.shlok.ezer.chat.ui

import com.shlok.ezer.core.engine.agent.talk.AttachmentLines
import com.shlok.ezer.strings.EnglishStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AttachmentMessageTest {
    @get:Rule val texts = EnglishStrings()

    @Test fun photosAndFilesAreSplitOutOfTheWords() {
        val text = "look at these two images and the contract for me\nAttachment:/workspace/inbox/IMG_1.jpg(1.2 MB)\nAttachment:/workspace/inbox/rental contract (draft).pdf(48 KB)\nAttachment:/workspace/inbox/b.HEIC(900 KB)"
        val p = AttachmentMessage.parse(text)
        assertEquals("look at these two images and the contract for me", p.words)
        assertEquals(listOf("IMG_1.jpg", "b.HEIC"), p.photos.map { it.name })
        assertEquals(listOf("1.2 MB", "900 KB"), p.photos.map { it.size })
        assertEquals(listOf(AttachmentMessage.Item("/workspace/inbox/rental contract (draft).pdf", "48 KB")), p.files)
        assertTrue(p.hasAttachments)
    }

    
    @Test fun oldMessagesParseTheSameWay() {
        val p = AttachmentMessage.parse("Attachment:/workspace/inbox/report sheet (1).csv(2 KB)\nAttachment:/workspace/inbox/x(512 B)")
        assertEquals("", p.words)
        assertEquals(listOf("/workspace/inbox/report sheet (1).csv", "/workspace/inbox/x"), p.files.map { it.path })
        assertEquals(listOf("2 KB", "512 B"), p.files.map { it.size })
        assertTrue(p.photos.isEmpty())
    }

    @Test fun linesThatOnlyLookLikeAttachmentsStayInTheWords() {
        for (t in listOf("Attachment:/etc/passwd(1 KB)", "Attachment:/workspace/inbox/a.pdf", "Attachment:/workspace/inbox/a.pdf(very large)", "have a look Attachment:/workspace/inbox/a.pdf(1 KB)")) {
            val p = AttachmentMessage.parse(t)
            assertFalse(t, p.hasAttachments)
            assertEquals(t, p.words)
        }
        assertEquals("an ordinary sentence", AttachmentMessage.parse("  an ordinary sentence ").words)
    }

    @Test fun composeWritesWhatParseReads() {
        val text = AttachmentLines.compose("look it up", listOf("/workspace/inbox/a.png" to "3 KB", "/workspace/inbox/b.docx" to "1.0 MB"))
        assertEquals("look it up\nAttachment: /workspace/inbox/a.png (3 KB)\nAttachment: /workspace/inbox/b.docx (1.0 MB)", text)
        val p = AttachmentMessage.parse(text)
        assertEquals("look it up", p.words)
        assertEquals(1, p.photos.size)
        assertEquals(1, p.files.size)
        assertEquals("Attachment: /workspace/inbox/a.png (3 KB)", AttachmentLines.compose("", listOf("/workspace/inbox/a.png" to "3 KB")))
        assertEquals(text, ChatViewModel.withAttachments("look it up", listOf("/workspace/inbox/a.png" to 3072L, "/workspace/inbox/b.docx" to 1024L * 1024)))
    }

    @Test fun plainDropsThePathLines() {
        assertEquals("check train times", AttachmentMessage.plain("check train times\nAttachment:/workspace/inbox/a.pdf(1 KB)"))
        assertEquals("Photo", AttachmentMessage.plain("Attachment:/workspace/inbox/a.jpg(1 KB)"))
        assertEquals("2 photos", AttachmentMessage.plain("Attachment:/workspace/inbox/a.jpg(1 KB)\nAttachment:/workspace/inbox/b.png(1 KB)"))
        assertEquals("a.pdf", AttachmentMessage.plain("Attachment:/workspace/inbox/a.pdf(1 KB)"))
        assertEquals("a.pdf and others (2 files)", AttachmentMessage.plain("Attachment:/workspace/inbox/a.pdf(1 KB)\nAttachment:/workspace/inbox/b.zip(1 KB)"))
        assertEquals("Photos and files", AttachmentMessage.plain("Attachment:/workspace/inbox/a.jpg(1 KB)\nAttachment:/workspace/inbox/b.zip(1 KB)"))
        assertEquals("no attachments\nsecond line", AttachmentMessage.plain("no attachments\nsecond line"))
    }

    @Test fun gridColumnsByCount() {
        assertEquals(1, PhotoGrid.columns(1))
        assertEquals(2, PhotoGrid.columns(2))
        assertEquals(3, PhotoGrid.columns(3))
        assertEquals(3, PhotoGrid.columns(4))
        assertEquals(3, PhotoGrid.columns(9))
        assertEquals(listOf(0, 1, 1, 1, 2, 2, 2, 3), listOf(0, 1, 2, 3, 4, 6, 5, 9).map(PhotoGrid::rows))
    }

    @Test fun badgeByExtension() {
        assertEquals("PDF", FileBadge.text("contract.pdf"))
        assertEquals("XLSX", FileBadge.text("table.xlsx"))
        assertEquals("Files", FileBadge.text("README"))
        assertEquals(FileBadge.Kind.Pdf, FileBadge.kind("a.PDF"))
        assertEquals(FileBadge.Kind.Sheet, FileBadge.kind("a.csv"))
        assertEquals(FileBadge.Kind.Doc, FileBadge.kind("a.docx"))
        assertEquals(FileBadge.Kind.Slides, FileBadge.kind("a.pptx"))
        assertEquals(FileBadge.Kind.Archive, FileBadge.kind("a.zip"))
        assertEquals(FileBadge.Kind.Other, FileBadge.kind("a.apk"))
    }

    private fun photo(n: Int) = PendingAttachment("content://m/$n", "p$n.jpg", 1L)
    private val file = PendingAttachment("content://f/1", "a.pdf", 1L)

    @Test fun traySelectsDeselectsAndStopsAtNine() {
        var items = emptyList<PendingAttachment>()
        for (i in 0 until AttachTray.LIMIT) {
            val t = AttachTray.toggle(items, photo(i))
            assertFalse(t.full)
            items = t.items
        }
        val full = AttachTray.toggle(items, photo(99))
        assertTrue(full.full)
        assertEquals(items, full.items)
        items = AttachTray.toggle(items, photo(3)).items
        assertEquals(AttachTray.LIMIT - 1, items.size)
        assertNull(AttachTray.order(items, "content://m/3"))
        assertEquals(4, AttachTray.order(items, "content://m/4"))
        assertFalse(AttachTray.toggle(items, photo(99)).full)
    }

    @Test fun trayAddSkipsDuplicatesAndCountsWhatDidNotFit() {
        val (items, dropped) = AttachTray.add(listOf(photo(0)), listOf(photo(0), file) + (1..9).map(::photo))
        assertEquals(AttachTray.LIMIT, items.size)
        assertEquals(listOf("content://m/0", "content://f/1"), items.take(2).map { it.uri })
        assertEquals(2, dropped)
        assertEquals(2, AttachTray.order(items, "content://m/1"))
        assertNull(AttachTray.order(items, "content://f/1"))
        assertFalse(file.photo)
        assertTrue(photo(1).photo)
    }

    @Test fun sendNeedsWordsOrAttachmentsAndNotWhileCopying() {
        assertFalse(AttachTray.canSend("", emptyList(), importing = false))
        assertFalse(AttachTray.canSend("  ", emptyList(), importing = false))
        assertTrue(AttachTray.canSend("hi", emptyList(), importing = false))
        assertTrue(AttachTray.canSend("", listOf(file), importing = false))
        assertFalse(AttachTray.canSend("hi", listOf(file), importing = true))
    }
}
