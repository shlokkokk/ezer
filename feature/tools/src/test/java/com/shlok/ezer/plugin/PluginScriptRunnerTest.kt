package com.shlok.ezer.plugin

import com.shlok.ezer.core.tool.ScriptResult
import com.shlok.ezer.core.tool.Risk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PluginScriptRunnerTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun scriptFile(body: String): File {
        val f = File(tmp.root, "s-${System.nanoTime()}.sh")
        f.writeText("#!/bin/sh\n$body\n")
        return f
    }

    private fun argsFile(): File = File(tmp.root, "args-${System.nanoTime()}.json").apply { writeText("{}") }

    @Test fun runsShAndCapturesStdout() = runBlocking {
        val r = PluginScriptRunner(shell = "sh")
        val out: ScriptResult = r.run(scriptFile("echo '{\"ok\":true}'"), argsFile(), emptyMap(), 5000)
        assertTrue(out.stdout.contains("\"ok\":true"))
        assertEquals(0, out.exitCode)
        assertTrue(!out.timedOut)
    }

    @Test fun realShellTimeoutKills() = runBlocking {
        val r = PluginScriptRunner(shell = "sh")
        val out: ScriptResult = r.run(scriptFile("exec sleep 30"), argsFile(), emptyMap(), 300)
        assertTrue(out.timedOut)
    }

    @Test fun stoppingTheTaskEndsTheScriptAtOnce() = runBlocking {
        val started = File(tmp.root, "started"); val survived = File(tmp.root, "survived")
        val script = scriptFile("echo $$ > ${started.path}; for i in 1 2 3 4 5 6 7 8 9 10; do sleep 0.2; done; echo x > ${survived.path}")
        val run = launch(Dispatchers.IO) { PluginScriptRunner(shell = "sh").run(script, argsFile(), emptyMap(), 60_000) }
        withTimeout(5_000) { while (started.length() == 0L) delay(10) }
        val pid = started.readText().trim().toLong()
        withTimeout(1_500) { run.cancelAndJoin() }
        withTimeout(1_500) { while (ProcessHandle.of(pid).map { it.isAlive }.orElse(false)) delay(10) }
        assertTrue(!survived.exists())
    }

    @Test fun stderrCaptured() = runBlocking {
        val r = PluginScriptRunner(shell = "sh")
        val out: ScriptResult = r.run(scriptFile("echo 'boom' >&2; exit 1"), argsFile(), emptyMap(), 5000)
        assertEquals(1, out.exitCode)
        assertTrue(out.stderr.contains("boom"))
    }

    @Test fun everyToolHasANameTheModelServicesTake() {
        assertEquals("plugin_com_ezer_purge-lite_scan", pluginToolName("com.ezer.purge-lite", "scan"))
        val odd = listOf("scan file", "scan.file", "scan_file", "\u00e9", "", "x".repeat(200), "x".repeat(201))
        val names = odd.map { pluginToolName("com.ezer.test", it) }
        names.forEach { assertTrue(it, Regex("[a-zA-Z0-9_-]{1,64}").matches(it)) }
        assertEquals("no two are the same", odd.size, names.toSet().size)
    }

    @Test fun toolSpecsMapEnabledPluginTools() {
        val files = tmp.newFolder("files")
        val dir = File(files, "plugins/com.ezer.purge-lite")
        dir.mkdirs()
        File(dir, "manifest.json").writeText(
            """{"schema":1,"id":"com.ezer.purge-lite","name":"x","version":"1.0.0","kind":"capability","permissions":["run-scripts"],"tools":[{"name":"scan","description":"d","script":"scripts/scan.sh"},{"name":"patch","description":"d","script":"scripts/patch.sh","risk":"write"}],"skills":[]}"""
        )
        val registry = PluginRegistry(files, CoroutineScope(Dispatchers.Unconfined), appVersion = "0.1.45")
        val specs = registry.toolSpecs()
        assertEquals(listOf("plugin_com_ezer_purge-lite_scan", "plugin_com_ezer_purge-lite_patch"), specs.map { it.name })
        assertEquals(Risk.Read, specs[0].risk)
        assertEquals(Risk.Write, specs[1].risk)
        assertEquals("scripts/scan.sh", specs[0].scriptPath)
    }

    @Test fun readCappedLimitsOutput() {
        val input = java.io.ByteArrayInputStream("a".repeat(1000).toByteArray())
        assertEquals(100, readCapped(input, 100).length)
    }
}
