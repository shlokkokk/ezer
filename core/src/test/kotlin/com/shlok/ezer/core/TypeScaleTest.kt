package com.shlok.ezer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Text sizes come from `EzerType`, so pages next to each other do not differ by half a point. */
class TypeScaleTest {
    @Test fun pagesTakeTheirTextSizesFromTheScale() {
        var files = 0
        val own = RepoSources().modules.flatMap { it.mainSourceDirs }.flatMap { dir ->
            dir.walkTopDown().filter { it.extension == "kt" }.onEach { files++ }
                .filter { file -> file.name !in OWN_SIZES && !file.name.startsWith("Capsule") }
                .flatMap { file -> file.readLines().filter { SIZE.containsMatchIn(it) }.map { "${file.name}: ${it.trim().take(90)}" } }
        }
        assertTrue("no files read", files > 0)
        assertEquals("use a style of EzerType", emptyList<String>(), own)
    }

    private companion object {
        val SIZE = Regex("""fontSize\s*=\s*[\d.]+\.sp""")

        /** The scale itself, the headings and code of an answer, and the name of the app where it is drawn as a logo. */
        val OWN_SIZES = setOf("Tokens.kt", "MarkdownText.kt", "ChatDrawer.kt")
    }
}
