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
            """{"schema":1,"id":"com.ezer.purge-lite","name":"x","version":"1.0.0","kind":"capability","permissions":["run-scripts"],"tools":[{"name":"scan","description":"d","script":"scripts/scan.sh"},{"name":"patch","description":"d","script":"scripts/patch.sh","risk":"write"},{"name":"look","description":"d","script":"scripts/look.sh","risk":"read"},{"name":"odd","description":"d","script":"scripts/odd.sh","risk":"harmless"}],"skills":[]}"""
        )
        val registry = PluginRegistry(files, CoroutineScope(Dispatchers.Unconfined), appVersion = "0.1.45")
        val specs = registry.toolSpecs()
        assertEquals(listOf("scan", "patch", "look", "odd").map { "plugin_com_ezer_purge-lite_$it" }, specs.map { it.name })
        assertEquals("Without a risk, or with an unknown one, it is asked about", listOf(Risk.External, Risk.Write, Risk.Read, Risk.External), specs.map { it.risk })
        assertEquals("scripts/scan.sh", specs[0].scriptPath)
    }

    /** Two names that become the same would stop every task from starting. */
    @Test fun twoPluginsWithTheSameToolNameLeaveOne() {
        val files = tmp.newFolder("files")
        for ((id, tool) in listOf("acme.mail" to "box_send", "acme.mail_box" to "send")) {
            val dir = File(files, "plugins/$id").apply { mkdirs() }
            File(dir, "manifest.json").writeText(
                """{"schema":1,"id":"$id","name":"$id","version":"1.0.0","kind":"capability","permissions":["run-scripts"],"tools":[{"name":"$tool","description":"d","script":"scripts/a.sh"}],"skills":[]}"""
            )
        }
        val notes = mutableListOf<String>()
        val registry = PluginRegistry(files, CoroutineScope(Dispatchers.Unconfined), appVersion = "0.1.45", log = { note, _ -> notes += note })
        assertEquals("both are on", 2, registry.enabledPlugins().size)
        assertEquals(listOf("plugin_acme_mail_box_send"), registry.toolSpecs().map { it.name })
        assertTrue("$notes", notes.any { "plugin_acme_mail_box_send" in it })
    }

    @Test fun readCappedLimitsOutput() {
        val input = java.io.ByteArrayInputStream("a".repeat(1000).toByteArray())
        assertEquals(100, readCapped(input, 100).length)
    }
}
