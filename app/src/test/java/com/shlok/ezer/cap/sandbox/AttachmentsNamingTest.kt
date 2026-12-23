package com.shlok.ezer.cap.sandbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.contracts.AttachmentRules

class AttachmentsNamingTest {
    @Test fun stripsSeparatorsKeepsChinese() {
        assertEquals("\u62a5\u8868 (1).csv", AttachmentRules.safeName("\u62a5\u8868 (1).csv"))
        assertEquals("etcpasswd", AttachmentRules.safeName("../etc/passwd"))
        assertEquals("ab.txt", AttachmentRules.safeName("a\\b.txt"))
        assertEquals("ab.txt", AttachmentRules.safeName("a\u0000\u0007\nb.txt"))
        assertEquals("invoicefdp.exe", AttachmentRules.safeName("invoice‮fdp.exe"))
        assertEquals("ab", AttachmentRules.safeName("a​ b"))
        assertEquals("attachment", AttachmentRules.safeName("/../\u0001"))
        assertEquals("hidden", AttachmentRules.safeName(".hidden"))
        val long = AttachmentRules.safeName("\u957f".repeat(300) + ".txt")
        assertTrue(long.toByteArray().size <= 240)
        assertTrue(long.endsWith(".txt"))
        assertEquals(120, AttachmentRules.safeName("a".repeat(300)).length)
        val emoji = AttachmentRules.safeName("😀".repeat(200))
        assertFalse(emoji.last().isHighSurrogate())
    }

    @Test fun numberedKeepsExtension() {
        assertEquals("a.csv", Attachments.numbered("a.csv", 1))
        assertEquals("a (2).csv", Attachments.numbered("a.csv", 2))
        assertEquals("README (3)", Attachments.numbered("README", 3))
        assertTrue(Attachments.numbered("x.tar.gz", 2).endsWith(".gz"))
    }

    @Test fun nameWithoutExtensionGetsOneFromItsType() {
        assertEquals("IMG_1234.jpg", Attachments.withExtension("IMG_1234", "jpg"))
        assertEquals("attachment.pdf", Attachments.withExtension(AttachmentRules.safeName(""), "pdf"))
        assertEquals("a.png", Attachments.withExtension("a.png", "jpg"))
        assertEquals("README", Attachments.withExtension("README", null))
        assertEquals("README", Attachments.withExtension("README", ""))
    }

    @Test fun onlyASpecificTypeGivesAnExtension() {
        assertEquals(null, Attachments.specificType("application/octet-stream"))
        assertEquals(null, Attachments.specificType("*/*"))
        assertEquals(null, Attachments.specificType("image/*"))
        assertEquals(null, Attachments.specificType("jpeg"))
        assertEquals(null, Attachments.specificType(null))
        assertEquals("image/jpeg", Attachments.specificType("image/jpeg"))
        assertEquals("text/plain", Attachments.specificType("Text/Plain; charset=utf-8"))
    }

    @Test fun shareQuotaPerTask() {
        val q = ShareQuota(maxFiles = 2, maxBytes = 100)
        q.reserve(10); q.reserve(20)
        val third = runCatching { q.reserve(1) }.exceptionOrNull() as com.shlok.ezer.core.workspace.SandboxError
        assertEquals("share_limit", third.code)
        q.release(20)
        q.reserve(60)
        q.settle(60, 10)
        val bytes = ShareQuota(maxBytes = 100)
        bytes.reserve(90); bytes.settle(90, 50)
        bytes.reserve(50)
        assertEquals("share_limit", (runCatching { bytes.reserve(1) }.exceptionOrNull() as com.shlok.ezer.core.workspace.SandboxError).code)
    }
}
