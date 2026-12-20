package com.shlok.ezer.diag

import com.shlok.ezer.core.RepoSources
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LogRuleTest {
    private val sources = RepoSources()
    private val bare = Regex("""(^|[^A-Za-z_.])Log\.(w|e)\(|android\.util\.Log\.(w|e)\(""")

    @Test fun warningsAndErrorsGoThroughEzerLog() {
        val files = sources.allKtFiles(includeCore = false, includeAppAndFeatures = true)
        assertTrue("Too few source files discovered (${files.size})", files.size >= 500)
        val bad = files.filter { it.name != "EzerLog.kt" }
            .flatMap { f ->
                f.readLines().withIndex().filter { (_, line) ->
                    val t = line.trim()
                    !t.startsWith("//") && !t.startsWith("*") && bare.containsMatchIn(t)
                }.map { (i, line) -> "${f.relativeTo(sources.root)}:${i + 1}: ${line.trim()}" }
            }.toList()
        assertTrue(
            "called directly Log.w / Log.e,these warnings do not get into the diagnostics bundle. change to EzerLog.w / EzerLog.e(same arguments,still enters logcat):\n" + bad.joinToString("\n"),
            bad.isEmpty(),
        )
    }
}
