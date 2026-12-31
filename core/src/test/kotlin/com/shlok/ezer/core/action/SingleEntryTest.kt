package com.shlok.ezer.core.action

import com.shlok.ezer.core.RepoSources
import com.shlok.ezer.core.engine.action.execution
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class SingleEntryTest {
    private val sources = RepoSources()
    /** The entry that runs today and the one that is to follow it. Nothing else may decide. */
    private val entries = listOf("action", "engine/action").map { File(sources.root, "core/src/main/kotlin/com/shlok/ezer/core/$it").canonicalPath + File.separator }
    private val roots = sources.allMainSourceDirs()

    
    private fun codeLines(): List<Triple<File, Int, String>> = roots.filter { it.isDirectory }.flatMap { root ->
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line ->
                val t = line.trim()
                if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")) null else Triple(f, i + 1, line)
            }
        }.toList()
    }

    private fun outsideAction(f: File) = entries.none(f.canonicalPath::startsWith)

    private fun offenders(pattern: Regex) = codeLines()
        .filter { (f, _, line) -> outsideAction(f) && pattern.containsMatchIn(line) }
        .map { (f, n, line) -> "${f.path}:$n: ${line.trim()}" }

    @Test fun sourcesAreFound() {
        assertTrue("Cannot find the source dir (working dir should be core/)", roots.first().isDirectory)
        assertTrue(codeLines().any { (f, _, line) -> !outsideAction(f) && "ActionPass()" in line })
    }

    @Test fun onlyTheExecutorHoldsThePass() {
        val bad = offenders(Regex("""\bActionPass\s*\(""")).filterNot { "class ActionPass" in it }
        assertTrue("These places mint their own execution tokens, bypassing the execution entry:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun onlyTheExecutorDecides() {
        val bad = offenders(Regex(
            """IrreversibleDetector\s*\.\s*(needsCheck|classify|hasLabelAt|unresolved)\b|\.\s*permits\s*\(|\.\s*noteWrite\s*\(|\bIrreversibleDetector\s*[,)]"""
        ))
        assertTrue("These places bypass the execution entry and decide directly:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun actionAndGuardDoNotDependOnTheLoop() {
        val bad = listOf("action", "engine/action", "safety/guard").flatMap { pkg ->
            File("src/main/kotlin/com/shlok/ezer/core/$pkg").walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
                f.readLines().filter { it.startsWith("import com.shlok.ezer.core.agent.") }.map { "${f.path}: $it" }
            }.toList()
        }
        assertTrue("The execution entry and guards depend back on the main loop:\n" + bad.joinToString("\n"), bad.isEmpty())
    }
}
