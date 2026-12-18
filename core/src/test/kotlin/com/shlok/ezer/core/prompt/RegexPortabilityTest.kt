package com.shlok.ezer.core.prompt

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RegexPortabilityTest {
    private val roots = listOf(File("src/main/kotlin"), File("../app/src/main/java"))
    private val call = Regex("""(?:Regex|Pattern\.compile)\(\s*(\"\"\"[\s\S]*?\"\"\"|"(?:[^"\\]|\\.)*")""")
    private val toRegex = Regex("""("(?:[^"\\]|\\.)*")\.toRegex\(""")

    @Test
    fun literalPatternsHaveNoBareBraces() {
        val offenders = roots.filter { it.isDirectory }.flatMap { root ->
            root.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
                f.readLines().mapIndexedNotNull { i, line ->
                    val t = line.trim()
                    if (t.startsWith("//") || t.startsWith("*")) return@mapIndexedNotNull null
                    (call.findAll(line) + toRegex.findAll(line)).map { pattern(it.groupValues[1]) }
                        .firstOrNull { hasBareBrace(it) }
                        ?.let { "${f.path}:${i + 1}: $it" }
                }.toList()
            }
        }
        assertTrue("Regexes contain an unescaped brace, which fails to compile on Android:\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }

    @Test
    fun detectorCatchesTheClass() {
        assertTrue(hasBareBrace("""\{\{([a-z0-9_]+)}}"""))
        assertTrue(hasBareBrace("""\{\d+}"""))
        assertTrue(!hasBareBrace("""\{\{([a-z0-9_]+)\}\}"""))
        assertTrue(!hasBareBrace("""\p{L}{1,8}\s{2}[{}]"""))
    }

    private fun pattern(lit: String) =
        if (lit.startsWith("\"\"\"")) lit.removeSurrounding("\"\"\"")
        else lit.removeSurrounding("\"").replace("\\\\", "\u0000").replace("\\\"", "\"").replace("\u0000", "\\")

    
    private fun hasBareBrace(pattern: String): Boolean {
        var p = pattern.replace(Regex("""\\[pP]\{[A-Za-z_=]+\}"""), "")
        p = p.replace(Regex("""\\[{}\\]"""), "")
        p = p.replace(Regex("""\[(?:\\.|[^\]])*]"""), "")
        p = p.replace(Regex("""\{\d+(,\d*)?}"""), "")
        return '{' in p || '}' in p
    }
}
