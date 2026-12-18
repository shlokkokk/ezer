package com.shlok.ezer.diag

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LogRuleTest {
    private val main = File("src/main/java/com/shlok/ezer")
    private val bare = Regex("""(^|[^A-Za-z_.])Log\.(w|e)\(|android\.util\.Log\.(w|e)\(""")

    @Test fun warningsAndErrorsGoThroughEzerLog() {
        assertTrue("cannot find the source folder (the working folder should be app/)", main.isDirectory)
        val bad = main.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") && it.name != "EzerLog.kt" }
            .flatMap { f ->
                f.readLines().withIndex().filter { (_, line) ->
                    val t = line.trim()
                    !t.startsWith("//") && !t.startsWith("*") && bare.containsMatchIn(t)
                }.map { (i, line) -> "${f.relativeTo(main)}:${i + 1}: ${line.trim()}" }
            }.toList()
        assertTrue(
            "called directly Log.w / Log.e,these warnings do not get into the diagnostics bundle. change to EzerLog.w / EzerLog.e(same arguments,still enters logcat):\n" + bad.joinToString("\n"),
            bad.isEmpty(),
        )
    }
}
