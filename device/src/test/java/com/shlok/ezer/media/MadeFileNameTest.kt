package com.shlok.ezer.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MadeFileNameTest {
    @Test fun aFileAlwaysHasTheEndingOfItsContent() {
        for ((asked, prompt, name) in listOf(
            Triple("cat", "x", "cat.png"), Triple("cat.png", "x", "cat.png"), Triple("cat.JPG", "x", "cat.png"), Triple("v1.5 plan", "x", "v1.5 plan.png"), Triple("a/b\\c", "x", "abc.png"), Triple(" ", "A dog", "A dog.png"),
            Triple(null, "Beach at 2.5 km", "Beach at 2.5 km.png"), Triple(null, "\n\n  A dog\nthat runs", "A dog.png"), Triple(null, "Go now.", "Go now.png"), Triple(null, "x".repeat(50), "x".repeat(24) + ".png"), Triple(".png", "x", "png.png"), Triple("...", "x", "png.png"),
        )) assertEquals("$asked $prompt", name, MadeFileName.of(asked, prompt, "png"))
    }

    @Test fun aLongNameKeepsItsEndingAndWholeSigns() {
        assertEquals("mp4", MadeFileName.of("n".repeat(300), "", "mp4").substringAfterLast('.'))
        assertFalse(MadeFileName.of(null, "n".repeat(23) + "\uD83D\uDE00", "wav").any { it.isSurrogate() })
    }
}
