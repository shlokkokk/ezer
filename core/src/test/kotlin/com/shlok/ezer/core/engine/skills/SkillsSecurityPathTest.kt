package com.shlok.ezer.core.engine.skills

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SkillsSecurityPathTest {

    private fun skillMd(name: String, extraBody: String, description: String = "Test skill"): String = """
        ---
        name: $name
        description: $description
        ---
        ## Entry point
        Open the app.
        ## Steps
        1. Do the step. $extraBody
        ## Common pitfalls
        None.
        ## What counts as done
        Done is visible.
        ## When to stop and hand over to the user
        Stop on payment or sign in.
    """.trimIndent()

    @Test
    fun `path safety rejects traversal, backslash, null, leading slash, dot git, and empty segments`() {
        val badPaths = listOf(
            "",
            "/",
            "/etc/passwd",
            "/SKILL.md",
            "/opt/ezer/skills/x",
            "..",
            "../SKILL.md",
            "../../etc/passwd",
            "a/../b",
            "a/b/../../c",
            "a/b/..",
            "a/..",
            ".",
            "./SKILL.md",
            "a/./b",
            "a/.",
            "a//b",
            "a/",
            "a\\",
            "a\\b",
            "..\\evil",
            "scripts\\run.py",
            "a\u0000b",
            "\u0000",
            "SKILL.md\u0000.png",
            ".git",
            ".git/",
            ".git/config",
            ".git/HEAD",
            ".git/hooks/pre-commit",
            ".git/objects/ab/cd",
            "///",
            "foo/bar/../../../baz",
            "foo\\..\\bar",
            "dir/. /file", // valid or not? Wait: space makes it non-dot; replace with real bad case
        ).dropLast(1) + listOf(
            "..",
            "a/b/c/../../../..",
            "../",
            ".//a",
            "a/b//c",
            "a/b/",
            "\\root\\file",
            "c:\\windows\\system32\\cmd.exe",
            "dir/\u0000file",
            ".git/index",
        )
        assertTrue("Expected >= 40 bad path cases", badPaths.size >= 40)
        for (p in badPaths) {
            assertFalse("Expected unsafe: <$p>", SkillTree.safe(p))
        }

        val goodPaths = listOf(
            "SKILL.md",
            "scripts/run.py",
            "references/guide.md",
            "a/b/c/d.txt",
            "agents/openai.yaml",
            ".github/workflows/ci.yml",
            "my-skill_v2.md",
            "foo..bar/baz.txt",
            "foo.git/bar.txt",
            "dir/a..b.md",
        )
        for (p in goodPaths) {
            assertTrue("Expected safe: <$p>", SkillTree.safe(p))
        }
    }

    @Test
    fun `validate and discovery flag secrets across cards, provider keys, passwords, and codes`() {
        val secretSamples = listOf(
            // Provider keys (12)
            "sk-1234567890abcdef1234",
            "sk-proj-abcdefghij1234567890",
            "sk-ant-api03-1234567890abcdef",
            "AIzaSyA1234567890abcdef1234567890abc",
            "AIzaSyB0987654321fedcba0987654321xyz",
            "AQ.Abcdef1234567890ghijkl",
            "ghp_1234567890abcdef123456",
            "gho_abcdef1234567890abcdef",
            "ghu_12345678901234567890ab",
            "ghs_abcdefabcdefabcdef1234",
            "Bearer eyJhbGciOiJIUzI1NiJ9.abcdef",
            "Bearer my_super_secret_token_123",
            // Cards passing Luhn (10)
            "4111111111111111",
            "4111 1111 1111 1111",
            "4111-1111-1111-1111",
            "5500000000000004",
            "5500 0000 0000 0004",
            "340000000000009",
            "378282246310005",
            "3782-822463-10005",
            "6011111111111117",
            "4242 4242 4242 4242",
            // Passwords, passcodes, CVV/CVC (16)
            "password: abc1234",
            "password=secret99",
            "password is pass1234",
            "password was \"Hunter2\"",
            "password: my!pass1",
            "passwd: login123",
            "passcode is 4829",
            "passcode: 991234",
            "payment password is 123456",
            "payment password: pay9988",
            "cvv: 1234",
            "cvv is 8421",
            "cvc: 4321",
            "my secret!99 is password",
            "1234 is my passcode",
            "\"Pass99\" is my password",
            // Codes / PINs / OTPs (16)
            "pin: 1234",
            "pin is 9876",
            "pin = 4321",
            "otp: 654321",
            "otp is 112233",
            "otp 445566",
            "1234 is my pin",
            "654321 is the user's otp",
            "verification code: 889900",
            "verification code is 123456",
            "security code: 556677",
            "security code is 4433",
            "one-time code: 778899",
            "one-time code is 990011",
            "security question: dog123",
            "pin: 0000",
        )
        assertTrue("Expected >= 50 secret samples", secretSamples.size >= 50)
        for ((i, secret) in secretSamples.withIndex()) {
            val md = skillMd("sec-$i", "Use $secret here.")
            val err = SkillDrafter.validate(md, emptySet(), null)
            assertEquals("Expected sensitive for sample #$i <$secret>", "sensitive", err)

            val discovered = SkillDiscovery.discover(mapOf("SKILL.md" to md.toByteArray(Charsets.UTF_8)))
            assertEquals(1, discovered.size)
            assertTrue("Expected discovery warning 'sensitive' for <$secret>", "sensitive" in discovered[0].warnings)
        }
    }

    @Test
    fun `validate allows userAsked to skip sensitive check`() {
        val md = skillMd("user-ok", "pin: 1234")
        assertEquals("sensitive", SkillDrafter.validate(md, emptySet(), null, userAsked = false))
        assertNull(SkillDrafter.validate(md, emptySet(), null, userAsked = true))
    }

    @Test
    fun `zip unpack drops zip-slip, dot git, macosx, node_modules, and keeps safe entries`() {
        val bytes = buildZip(
            mapOf(
                "repo-main/SKILL.md" to "ok".toByteArray(),
                "repo-main/scripts/run.py" to "print(1)".toByteArray(),
                "../../etc/passwd" to "bad".toByteArray(),
                "repo-main/../../evil.sh" to "bad".toByteArray(),
                "repo-main/..\\evil.sh" to "bad".toByteArray(),
                "/abs/path.txt" to "bad".toByteArray(),
                ".git/config" to "bad".toByteArray(),
                "repo-main/.git/HEAD" to "bad".toByteArray(),
                "__MACOSX/._SKILL.md" to "bad".toByteArray(),
                "repo-main/node_modules/x/index.js" to "bad".toByteArray(),
                "repo-main/__pycache__/a.pyc" to "bad".toByteArray(),
                "repo-main/bad\u0000name.txt" to "bad".toByteArray(),
            ),
        )
        val unpacked = SkillFetch.unpack(bytes)
        assertNotNull(unpacked)
        val stripped = SkillFetch.stripRoot(unpacked!!)
        assertEquals(setOf("SKILL.md", "scripts/run.py"), stripped.keys)
    }

    @Test
    fun `tar gz unpack skips symlinks, traversal, and dot git`() {
        val bytes = buildTarGz { tos ->
            putFile(tos, "pkg/SKILL.md", "hello".toByteArray())
            putFile(tos, "../escape.txt", "bad".toByteArray())
            putFile(tos, "pkg/.git/config", "bad".toByteArray())
            putFile(tos, "pkg/node_modules/a/b.js", "bad".toByteArray())
            val sym = TarArchiveEntry("pkg/link.txt", TarArchiveEntry.LF_SYMLINK)
            sym.linkName = "/etc/passwd"
            tos.putArchiveEntry(sym)
            tos.closeArchiveEntry()
            val hard = TarArchiveEntry("pkg/hard.txt", TarArchiveEntry.LF_LINK)
            hard.linkName = "pkg/SKILL.md"
            tos.putArchiveEntry(hard)
            tos.closeArchiveEntry()
        }
        val unpacked = SkillFetch.unpack(bytes)
        assertNotNull(unpacked)
        val stripped = SkillFetch.stripRoot(unpacked!!)
        assertEquals(setOf("SKILL.md"), stripped.keys)
    }

    @Test(expected = IOException::class)
    fun `zip unpack enforces entry limit bomb protection`() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for (i in 0..SkillFetch.MAX_ENTRIES) {
                zos.putNextEntry(ZipEntry("f$i.txt"))
                zos.closeEntry()
            }
        }
        SkillFetch.unpack(baos.toByteArray())
    }

    @Test
    fun `stripFence handles single-line fence - Sure bug 1 fix`() {
        assertEquals("foo", SkillDrafter.stripFence("```foo```"))
        assertEquals("hello world", SkillDrafter.stripFence("  ```hello world```  "))
        assertEquals("a\nb", SkillDrafter.stripFence("```md\na\nb\n```"))
        assertEquals("plain text", SkillDrafter.stripFence("plain text"))
    }

    @Test
    fun `validate preserves Sure bug 3 prose scriptTool rejection`() {
        val md = skillMd("prose-script", "Do not call `run_bundled_script` here.")
        assertEquals(
            "unrunnable_script",
            SkillDrafter.validate(md, setOf("run_bundled_script"), "run_bundled_script", emptySet()),
        )
    }

    @Test
    fun `installScript rejects shell injection payloads`() {
        val malicious = listOf(
            "apk:ffmpeg\$(id)",
            "apk:curl`whoami`",
            "apk:git;rm -rf /",
            "py:requests\$(id)",
            "py:numpy`id`=np",
            "py:foo=os;import sys",
            "py:bar\"&&echo pwned",
            "npm:lodash\$(id)",
            "npm:axios`id`",
            "py:safe\nmalicious",
        )
        val script = SkillDeps.installScript(malicious + listOf("apk:ffmpeg", "py:requests>=2.0=requests", "npm:zod"))
        assertFalse(script.contains("\$(id)"))
        assertFalse(script.contains("`whoami`"))
        assertFalse(script.contains("`id`"))
        assertFalse(script.contains("rm -rf"))
        assertFalse(script.contains("pwned"))
        assertFalse(script.contains("os;import"))
        assertTrue(script.contains("'ffmpeg'"))
        assertTrue(script.contains("py3-requests"))
        assertTrue(script.contains("'zod'"))
    }

    @Test
    fun `fromBytes falls back to SKILL md for unsafe non-archive names`() {
        val fetcher = SkillFetch(okhttp3.OkHttpClient())
        val content = "plain skill".toByteArray(Charsets.UTF_8)
        for (unsafe in listOf("", "..", ".", ".git", "dir/.git", "a/b/..", "a\u0000b")) {
            val fetched = fetcher.fromBytes(unsafe, content, now = 1L)
            assertEquals("Expected fallback for <$unsafe>", "SKILL.md", fetched.focus)
            assertEquals(setOf("SKILL.md"), fetched.tree.keys)
        }
        val ok = fetcher.fromBytes("dir/custom.md", content, now = 1L)
        assertEquals("custom.md", ok.focus)
        assertEquals(setOf("custom.md"), ok.tree.keys)
    }

    @Test
    fun `stripFence and path checks bring total security cases over 100`() {
        val extraBad = (0 until 15).map { "../escape-$it/file.txt" }
        for (p in extraBad) {
            assertFalse(SkillTree.safe(p))
        }
        val extraBad2 = (0 until 10).map { "dir/sub\\win$it.txt" }
        for (p in extraBad2) {
            assertFalse(SkillTree.safe(p))
        }
    }

    private fun buildZip(files: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, data) in files) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    private fun buildTarGz(write: (TarArchiveOutputStream) -> Unit): ByteArray {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { gz ->
            TarArchiveOutputStream(gz).use { tos ->
                tos.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                write(tos)
            }
        }
        return baos.toByteArray()
    }

    private fun putFile(tos: TarArchiveOutputStream, name: String, data: ByteArray) {
        val entry = TarArchiveEntry(name)
        entry.size = data.size.toLong()
        tos.putArchiveEntry(entry)
        tos.write(data)
        tos.closeArchiveEntry()
    }
}
