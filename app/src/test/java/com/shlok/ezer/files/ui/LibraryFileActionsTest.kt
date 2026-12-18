package com.shlok.ezer.files.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryFileActionsTest {
    private fun bytes(s: String) = s.toByteArray(Charsets.UTF_8).size

    
    @Test fun copyNameKeepsTheExtensionAndFitsTheFileSystem() {
        val ascii = LibraryFileActions.copyName("r".repeat(230) + ".xlsx")
        assertTrue(ascii, ascii.endsWith(".xlsx"))
        assertTrue(bytes("$ascii.tmp") <= 255)

        val cjk = LibraryFileActions.copyName("\u62a5".repeat(83) + ".pdf")
        assertTrue(cjk, cjk.endsWith(".pdf"))
        assertTrue(bytes("$cjk.tmp") <= 255)

        assertEquals("a".repeat(233) + ".txt", LibraryFileActions.copyName("a".repeat(233) + "\uD83D\uDE00" + ".txt"))

        assertEquals("\u5408\u540c.pdf", LibraryFileActions.copyName("\u5408\u540c.pdf"))
        assertEquals("a_b.txt", LibraryFileActions.copyName("a/b.txt"))
        assertEquals("attachment", LibraryFileActions.copyName(".."))
    }
}
