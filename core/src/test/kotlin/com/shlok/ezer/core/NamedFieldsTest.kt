package com.shlok.ezer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A screen reader reads the name of an empty text field. The shared `EzerTextField` gets it from its label and placeholder. */
class NamedFieldsTest {
    @Test fun everyTextFieldHasAName() {
        var fields = 0
        val silent = RepoSources().modules.flatMap { it.mainSourceDirs }.flatMap { dir ->
            dir.walkTopDown().filter { it.extension == "kt" && it.name != "TextFields.kt" }.flatMap { file ->
                calls(file.readText()).onEach { fields++ }
                    .filter { "nameWhenEmpty(" !in it && "contentDescription = " !in it }.map { "${file.name}: ${it.trim().take(60)}" }
            }
        }
        assertTrue("no fields read", fields > 0)
        assertEquals("add nameWhenEmpty(value, hint)", emptyList<String>(), silent)
    }

    private fun calls(code: String): Sequence<String> = Regex("""\bBasicTextField\(""").findAll(code).map { call ->
        val from = call.range.last + 1
        var open = 1
        var at = from
        while (at < code.length && open > 0) {
            when (code[at]) { '(' -> open++; ')' -> open-- }
            at++
        }
        code.substring(from, at - 1)
    }
}
