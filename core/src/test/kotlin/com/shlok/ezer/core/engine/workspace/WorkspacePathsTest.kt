package com.shlok.ezer.core.engine.workspace

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.random.Random

class WorkspacePathsTest {
    private val tmp = Files.createTempDirectory("paths").toFile()
    private val root = File(tmp, "ws").apply { mkdirs() }
    private val outside = File(tmp, "outside").apply { mkdirs(); File(this, "secret").writeText("key") }

    @After fun tearDown() = tmp.wipe()

    @Test fun cleansPathsAsPromised() {
        val expected = mapOf(
            "." to "/workspace", "//workspace//a/" to "/workspace/a", "./a//c/../b.txt" to "/workspace/a/b.txt", "a/.." to "/workspace",
            "a/../.." to null, ".." to null, "/" to null, "" to null, "a\u0000b" to null,
            "/opt/ezer/mcp-cache/x" to null, "/root" to null, "..." to "/workspace/...", " a " to "/workspace/ a ",
            "a\\b" to "/workspace/a\\b", "%2e%2e/x" to "/workspace/%2e%2e/x", "~" to "/workspace/~",
            "/workspacex/a" to null, "/opt/ezer/skillsx" to null, "/Workspace/a" to null, "../../../etc" to null,
            "/opt/ezer/skills/../../../x" to null, "/opt/ezer/skills/../../../workspace/q" to "/workspace/q",
            "/workspace/../workspace/a" to "/workspace/a", "link/../x" to "/workspace/x", "/opt/ezer/skills/" to "/opt/ezer/skills",
        )
        for ((path, clean) in expected) assertEquals(path, clean, WorkspacePaths.normalize(path))
        assertEquals("/workspace/sub/x", WorkspacePaths.normalize("x", "/workspace/sub/"))
        assertNull(WorkspacePaths.normalize("a", "x"))
        assertNull(WorkspacePaths.normalize("a", "/workspace/\u0000"))
        assertEquals("/workspace/" + "a".repeat(10_000), WorkspacePaths.normalize("a".repeat(10_000)))
    }

    @Test fun savedPathsStayAsTheyAre() {
        for (p in listOf("/workspace/inbox/a (2).pdf", "/workspace/.ezer/out-3.txt", "/workspace/screens/s123.jpg", "/opt/ezer/skills/imported/n/SKILL.md"))
            assertEquals(p, WorkspacePaths.normalize(p))
    }

    @Test fun anyMixOfPartsEndsInsideOrIsRefused() {
        val random = Random(7)
        val parts = listOf("..", "..", ".", "", "workspace", "opt", "ezer", "skills", "a", "b c")
        repeat(20_000) {
            val path = (if (random.nextBoolean()) "/" else "") + List(random.nextInt(9)) { parts.random(random) }.joinToString("/")
            val clean = WorkspacePaths.normalize(path) ?: return@repeat
            assertTrue(path, clean == "/workspace" || clean.startsWith("/workspace/") || clean == "/opt/ezer/skills" || clean.startsWith("/opt/ezer/skills/"))
            assertFalse(path, clean.split('/').any { it == ".." || it == "." } || "//" in clean)
            assertEquals(clean, WorkspacePaths.normalize(clean))
        }
    }

    @Test fun onlyTheWorkspaceIsWritable() {
        assertTrue(WorkspacePaths.isWritable("/workspace") && WorkspacePaths.isWritable("/workspace/a"))
        assertFalse(WorkspacePaths.isWritable("/opt/ezer/skills/a") || WorkspacePaths.isWritable("/workspacex"))
    }

    @Test fun namesThatLieAreNotPlain() {
        for (n in listOf("", ".", "..", "a/b", "a\\b", "report\u202Efdp.exe", "a\u200Bb", "a\u2028b", "a\u2029", "\u0085", "\u007F", "a\nb", "a\u0000", "\uFEFFa", "a\u00ADb", "\uDB40\uDC41", "\uD83D\uDC68\u200D\uD83D\uDC69"))
            assertFalse(n, WorkspacePaths.plainName(n))
        for (n in listOf("   ", ".a", "-a", "a:*?", "...", "\uD83D\uDE00.png", "x".repeat(500), "r\u00E9sum\u00E9.pdf")) assertTrue(n, WorkspacePaths.plainName(n))
        for (cp in listOf(0, 0x1F, 0x7F, 0x9F, 0x200B, 0x202A, 0x202E, 0x2066, 0x2069, 0x2028, 0x2029, 0xFEFF)) assertTrue(WorkspacePaths.hiddenChar(cp))
        for (cp in listOf(0x20, 0x7E, 0xA0, 0x202F, 0x3000)) assertFalse(WorkspacePaths.hiddenChar(cp))
    }

    @Test fun linksThatLeadOutHaveNoHostFile() {
        File(root, "inner").mkdirs()
        link(File(root, "out"), outside)
        link(File(root, "dead"), File(outside, "not-yet"))
        link(File(root, "deadInside"), File(root, "not-yet"))
        link(File(root, "loop"), File(root, "loop"))
        link(File(root, "parent"), tmp)
        Files.createSymbolicLink(File(root, "relative").toPath(), Path.of("../outside"))
        link(File(root, "chain"), File(root, "out"))
        for (p in listOf("out", "out/secret", "out/new/file", "dead", "dead/x", "deadInside", "loop", "loop/x", "parent", "parent/ws/inner", "relative/secret", "chain/secret", "../x", "inner/../inner", "a\u0000"))
            assertNull(p, WorkspacePaths.resolveHost(root, p))
        assertFalse(File(outside, "not-yet").exists())
    }

    @Test fun linksThatStayInsideAreFollowedAndMissingPartsAreFine() {
        File(root, "inner").mkdirs()
        link(File(root, "ok"), File(root, "inner"))
        link(File(root, "ok2"), File(root, "ok"))
        link(File(root, "top"), root)
        val real = root.canonicalFile
        assertEquals(File(real, "inner/f"), WorkspacePaths.resolveHost(root, "ok2/f"))
        assertEquals(File(real, "inner"), WorkspacePaths.resolveHost(root, "top/ok"))
        assertEquals(File(real, "new/file.txt"), WorkspacePaths.resolveHost(root, "/new//./file.txt/"))
        assertEquals(real, WorkspacePaths.resolveHost(root, ""))
        assertEquals(File(tmp.canonicalFile, "none/a"), WorkspacePaths.resolveHost(File(tmp, "none"), "a"))
    }

    @Test fun aRootBehindALinkComparesRealPlaces() {
        val alias = File(tmp, "alias").also { link(it, tmp) }
        assertEquals(File(root.canonicalFile, "a"), WorkspacePaths.resolveHost(File(alias, "ws"), "a"))
        link(File(root, "x"), outside)
        assertNull(WorkspacePaths.resolveHost(File(alias, "ws"), "x"))
        assertNull(WorkspacePaths.resolveHost(File("/"), "etc"))
    }
}
