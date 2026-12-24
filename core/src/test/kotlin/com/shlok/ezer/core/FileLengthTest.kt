package com.shlok.ezer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** No production file may grow past [LIMIT] lines. The ones that are longer today are listed and may only shrink. */
class FileLengthTest {
    private val sources = RepoSources()

    @Test fun longFilesCanOnlyShrink() {
        val listed = File(sources.root, "core/src/test/resources/repo-rules/long-files.txt").readLines()
            .map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
            .associate { line -> line.substringBefore('=').trim() to line.substringAfter('=').trim().toInt() }
        val problems = problems(lengths(), listed)
        assertTrue(problems.joinToString("\n", prefix = "\n"), problems.isEmpty())
    }

    @Test fun everySourceIsCounted() {
        val files = lengths()
        assertTrue("only ${files.size} files found", files.size >= 1_500)
        assertTrue("ui/EzerRoot.kt" in files && "core/agent/AgentLoop.kt" in files)
    }

    @Test fun theRuleFindsEachProblem() {
        val listed = mapOf("a/Long.kt" to 900)
        assertEquals(emptyList<String>(), problems(mapOf("a/Long.kt" to 900, "b/Short.kt" to LIMIT), listed))
        assertEquals(emptyList<String>(), problems(mapOf("a/Long.kt" to 880), listed))
        assertEquals(1, problems(mapOf("a/Long.kt" to 901), listed).size)
        assertEquals(1, problems(mapOf("a/Long.kt" to 900, "b/New.kt" to LIMIT + 1), listed).size)
        assertEquals("a split file leaves the list", 1, problems(mapOf("a/Long.kt" to LIMIT), listed).size)
        assertEquals("a deleted file leaves the list", 1, problems(emptyMap(), listed).size)
    }

    private fun problems(lengths: Map<String, Int>, listed: Map<String, Int>): List<String> =
        lengths.filterValues { it > LIMIT }.mapNotNull { (path, lines) ->
            val allowed = listed[path]
            when {
                allowed == null -> "$path has $lines lines, the limit is $LIMIT. Split it"
                lines > allowed -> "$path grew from $allowed to $lines lines. Long files may only shrink"
                else -> null
            }
        } + listed.keys.filter { (lengths[it] ?: 0) <= LIMIT }.map { "$it is not over $LIMIT lines any more. Remove it from long-files.txt" }

    /** Paths start below `com/shlok/ezer`, so moving a file to another module does not change the list. */
    private fun lengths(): Map<String, Int> = sources.allMainSourceDirs().flatMap { dir ->
        dir.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .map { it.relativeTo(dir).invariantSeparatorsPath.removePrefix("com/shlok/ezer/") to it.useLines { l -> l.count() } }
    }.groupBy({ it.first }, { it.second }).mapValues { (_, lines) -> lines.max() }

    private companion object {
        const val LIMIT = 700
    }
}
