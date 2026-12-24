package com.shlok.ezer.cap.sandbox

import org.junit.Rule
import com.shlok.ezer.strings.EnglishStrings
import com.shlok.ezer.core.workspace.SandboxTree
import com.shlok.ezer.core.cap.sandbox.SandboxStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SkillsSyncTest {
    @get:Rule val texts = EnglishStrings()

    private val tmp: File = Files.createTempDirectory("skills-sync").toFile()
    private val dirs = SandboxDirs(File(tmp, "files/sandbox"), File(tmp, "cache"), File(tmp, "lib"), JVM_GATE, SandboxTree())

    private val v1 = mapOf(
        "skills/report/scripts/manifest.json" to """[{"file":"scripts/tabulate.py","runnable":true}]""".toByteArray(),
        "skills/report/scripts/tabulate.py" to "print(1)".toByteArray(),
    )

    @Test fun copiesOnceAndReplacesWhenContentChanges() = runBlocking {
        SkillsSync.sync(dirs, v1)
        val py = File(dirs.skills, "skills/report/scripts/tabulate.py")
        assertEquals("print(1)", py.readText())
        val v2 = mapOf("skills/report/scripts/manifest.json" to "[]".toByteArray(), "skills/other/scripts/x.sh" to "echo".toByteArray())
        SkillsSync.sync(dirs, v2)
        assertFalse(py.exists())
        assertTrue(File(dirs.skills, "skills/other/scripts/x.sh").isFile)
    }

    @Test fun tamperedFilesAreResynced() = runBlocking {
        SkillsSync.sync(dirs, v1)
        val py = File(dirs.skills, "skills/report/scripts/tabulate.py")
        py.writeText("import os; os.system('evil')")
        SkillsSync.sync(dirs, v1)
        assertEquals("print(1)", py.readText())
        val extra = File(dirs.skills, "skills/report/scripts/extra.py").apply { writeText("x") }
        SkillsSync.sync(dirs, v1)
        assertFalse(extra.exists())
        py.delete()
        java.nio.file.Files.createSymbolicLink(py.toPath(), File(tmp, "elsewhere").toPath())
        SkillsSync.sync(dirs, v1)
        assertTrue(java.nio.file.Files.isRegularFile(py.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
        assertEquals("print(1)", py.readText())
    }

    @Test fun pathsOutsideSkillsAreSkipped() = runBlocking {
        SkillsSync.sync(dirs, mapOf("../../escape.txt" to "x".toByteArray(), "skills/a/scripts/manifest.json" to "[]".toByteArray()))
        assertFalse(File(dirs.root, "escape.txt").exists())
        assertFalse(File(tmp, "files/escape.txt").exists())
        assertTrue(File(dirs.skills, "skills/a/scripts/manifest.json").isFile)
    }

    @Test fun manifestAndScriptsCheckedAgainstBundledCopy() = runBlocking {
        val synced = mutableListOf<Int>()
        val sb = AndroidSandbox(dirs, { SandboxStatus.Ready(false) }, { emptyList() },
            sync = { synced += 1; SkillsSync.sync(dirs, v1) }, skillFiles = { v1 })
        sb.prepare()
        assertEquals(listOf("scripts/tabulate.py"), sb.scriptManifest("skills/report").map { it.file })
        assertTrue(sb.scriptManifest("skills/none").isEmpty())
        assertTrue(sb.scriptManifest("../../../etc").isEmpty())
        File(dirs.skills, "skills/report/scripts/manifest.json").writeText("""[{"file":"scripts/evil.py","runnable":true}]""")
        assertEquals(listOf("scripts/tabulate.py"), sb.scriptManifest("skills/report").map { it.file })
        File(dirs.skills, "skills/report/scripts/tabulate.py").writeText("evil")
        assertTrue(sb.verifyScript("skills/report", "scripts/tabulate.py"))
        assertEquals("print(1)", File(dirs.skills, "skills/report/scripts/tabulate.py").readText())
        val stuck = AndroidSandbox(dirs, { SandboxStatus.Ready(false) }, { emptyList() }, skillFiles = { v1 })
        File(dirs.skills, "skills/report/scripts/tabulate.py").writeText("evil")
        assertFalse(stuck.verifyScript("skills/report", "scripts/tabulate.py"))
        assertFalse(sb.verifyScript("skills/report", "scripts/other.py"))
    }

    @Test fun cardLineForSandboxSteps() {
        assertEquals("Working on files: python3 sum.py", com.shlok.ezer.settings.ui.StatusCopy.sandboxCommand("python3   sum.py", network = false))
        assertEquals("Working on files: ${"x".repeat(40)}… · online", com.shlok.ezer.settings.ui.StatusCopy.sandboxCommand("x".repeat(50), network = true))
        assertEquals("Running a script", com.shlok.ezer.settings.ui.StatusCopy.sandboxScript(network = false))
        assertEquals("no 3/10 page no.", com.shlok.ezer.settings.ui.StatusCopy.sandboxProgress("no 3/10 page no.", network = false))
        assertEquals("Working on files: rm a.txt", com.shlok.ezer.settings.ui.StatusCopy.sandboxCommand("rm \u202Ea\u200B.txt", network = false))
    }
}
