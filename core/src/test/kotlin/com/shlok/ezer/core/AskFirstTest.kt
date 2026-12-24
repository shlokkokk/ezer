package com.shlok.ezer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A red row in a sheet deletes something for good, so it says what is lost before it does: `question = Question(...)`. */
class AskFirstTest {
    @Test fun everyRedSheetRowAsksFirst() {
        var red = 0
        val silent = RepoSources().modules.flatMap { it.mainSourceDirs }.flatMap { dir ->
            dir.walkTopDown().filter { it.extension == "kt" }.flatMap { file ->
                arguments(file.readText()).filter { "destructive = true" in it }.onEach { red++ }
                    .filter { "question = " !in it && file.name !in ASKS_ITSELF }.map { "${file.name}: ${it.take(60)}" }
            }
        }
        assertTrue("no red rows read", red > 0)
        assertEquals("give these rows a question", emptyList<String>(), silent)
    }

    @Test fun theArgumentsEndWhereTheBracketCloses() =
        assertEquals(listOf("a(b), destructive = true"), arguments("SheetAction(a(b), destructive = true) { question = x }").toList())

    /** Opens a dialog of its own that says more than one line. */
    private val ASKS_ITSELF get() = setOf("PlansScreen.kt")

    private fun arguments(code: String): Sequence<String> = Regex("""\bSheetAction\(""").findAll(code).map { call ->
        var open = 1
        val from = call.range.last + 1
        var at = from
        while (at < code.length && open > 0) {
            when (code[at]) { '(' -> open++; ')' -> open-- }
            at++
        }
        code.substring(from, at - 1)
    }
}
