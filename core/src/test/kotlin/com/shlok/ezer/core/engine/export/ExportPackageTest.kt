package com.shlok.ezer.core.engine.export

import com.shlok.ezer.core.export.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.random.Random

class ExportPackageTest {
    private fun File.put(path: String, text: String = "abc") = File(this, path).apply { parentFile.mkdirs(); writeText(text) }
    private inline fun <reified E : Throwable> fails(action: () -> Unit) {
        try {
            action()
        } catch (e: Throwable) {
            assertTrue("$e", e is E)
            return
        }
        fail("no ${E::class.simpleName}")
    }

    @Test fun aPathCannotLeaveItsFolder() {
        for (bad in listOf("", " ", "/a", "\\a", "a\\b", "C:/a", "c:a", "a//b", "a/", "../a", "a/../b", "./a", "a/.", "..")) {
            fails<IllegalArgumentException> { ExportNames.entryPath(bad) }
            inFolder { root -> fails<IllegalArgumentException> { DirectoryExportSink(root).open(bad) } }
        }
        for (good in listOf("a", "assets/a:b.txt", "a/..b", "a b/c")) assertEquals(good, ExportNames.entryPath(good))
    }

    @Test fun anyNameBecomesOneThatCanBeStored() = inFolder { root ->
        val random = Random(4)
        val parts = listOf("a", ".", " ", "/", "\\", "\u202E", "\u200D", "\u0000", "\n", "\u0939\u093f", "\ud83d\ude00", "\ud83d", "\ude00", "CON", ":", "*", ".txt", "\u4e2d", "e\u0301", "x".repeat(70), "\u4e2d".repeat(50))
        repeat(20_000) {
            val name = buildString { repeat(random.nextInt(12)) { append(parts.random(random)) } }
            for (safe in listOf(ExportNames.safeFileName(name), ExportNames.folder(name, "chat"))) {
                assertTrue(name, safe.isNotEmpty() && safe.codePointCount(0, safe.length) <= 120 && safe.toByteArray().size <= 240)
                assertTrue(name, safe.none { it in "/\\:*?\"<>|\u0000\u202E" } && !safe.endsWith('.') && !safe.endsWith(' ') && !safe.startsWith('.'))
                assertEquals("twice", safe, ExportNames.safeFileName(safe))
            }
            if (it % 100 == 0) File(root, ExportNames.safeFileName(name)).writeText("x")
        }
        assertEquals("gnp.exe", ExportNames.safeFileName("\u202Egnp.exe"))
        val persian = "\u0645\u06cc\u200c\u062e\u0648\u0627\u0647\u0645.txt"
        assertEquals("Joiners belong to the word", persian, ExportNames.safeFileName(persian))
        assertEquals("Trip toRome", ExportNames.folder("Trip: to/Rome?", "chat"))
        assertEquals("chat", ExportNames.folder("...", "chat"))
        assertEquals("The sign in front counts too", 60, ExportNames.folder("CON." + "x".repeat(80), "chat").length)
        assertEquals("a.tar (2).gz", ExportNames.unique("a.tar.gz", mutableSetOf("a.tar.gz")))
        assertEquals(".pdf", ExportNames.fit("v".repeat(300) + ".pdf").takeLast(4))
    }

    @Test fun thousandsOfEqualNamesAreQuickAndDifferent() {
        val names = UniqueNames()
        val name = "\u0939".repeat(100) + ".jpg"
        val given = List(5_000) { names.take(name) }
        assertEquals(5_000, given.toSet().size)
        assertTrue(given.all { it.toByteArray().size <= 240 && it.endsWith(".jpg") })
        assertEquals(listOf("a (2).txt", "a.txt", "a (3).txt"), UniqueNames().let { listOf(it.take("a (2).txt"), it.take("a.txt"), it.take("A.txt").lowercase()) })
    }

    @Test fun aZipHoldsTheFilesAndNothingElse() = inFolder { root ->
        val staging = File(root, "s").apply { mkdirs() }
        staging.put("document.md")
        staging.put("assets/manifest.json", "mine")
        File(staging, "empty").mkdirs()
        val outside = root.put("outside.txt", "secret")
        Files.createSymbolicLink(File(staging, "link").toPath(), outside.toPath())
        Files.createSymbolicLink(File(staging, "folder").toPath(), root.toPath())
        val entries = ExportPackage.contentEntries(staging)
        assertEquals(listOf("assets/manifest.json", "document.md"), entries.map { it.path })
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", entries[1].sha256)
        assertEquals(entries[1].sha256, ExportPackage.sha256(File(staging, "document.md")))
        ExportPackage.writeManifest(staging, ExportManifest(
            appVersion = "1.0", exportedAt = "2026-11-03T00:00:00Z", conversation = ManifestConversation("c1", "Trip"), selection = ManifestSelection(1, 3, true),
            content = ManifestContent(false, true, true, false, false, "secrets"), counts = ManifestCounts(3, 0, 1), entries = entries,
        ))
        val out = File(root, "new/x.zip")
        ExportPackage.zip(staging, out)
        ZipFile(out).use { zip ->
            assertEquals(listOf("assets/manifest.json", "document.md", "manifest.json"), zip.entries().toList().map { it.name })
            assertArrayEquals("abc".toByteArray(), zip.getInputStream(zip.getEntry("document.md")).readBytes())
            val manifest = zip.getInputStream(zip.getEntry("manifest.json")).reader().readText()
            assertTrue(manifest, manifest.startsWith("{\n    \"format\": \"ezer.conversation-export\",\n    \"version\": 1,\n    \"appVersion\": \"1.0\",") && "\"warnings\": []" in manifest)
        }
        assertFalse("Two files next to the manifest", ExportPackage.copySingle(staging, File(root, "single")))
        assertFalse(File(root, "single").exists())
        File(staging, "assets").deleteRecursively()
        assertTrue(ExportPackage.copySingle(staging, File(root, "single")))
        assertEquals("abc", File(root, "single").readText())
        assertEquals(0, ExportPackage.contentEntries(File(root, "nowhere")).size)
    }

    @Test fun twoChatsShareOneZipThatStaysOpen() = inFolder { root ->
        root.put("document.md")
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            ExportPackage.addTo(zip, root, "one")
            ExportPackage.addTo(zip, root, "two")
        }
        val file = File(root, "x.zip").apply { writeBytes(bytes.toByteArray()) }
        assertEquals(listOf("one/document.md", "two/document.md"), ZipFile(file).use { zip -> zip.entries().toList().map { it.name } })
        fails<IllegalArgumentException> { ExportPackage.addTo(ZipOutputStream(ByteArrayOutputStream()), root, "..") }
    }

    @Test fun aBrokenTargetIsRemoved() = inFolder { root ->
        val staging = File(root, "s")
        staging.put("document.md", "x".repeat(300_000))
        val out = File(root, "x.zip")
        for (n in 1..4) {
            var calls = 0
            val stop = { if (++calls == n) throw CancellationException("stop") }
            fails<CancellationException> { ExportPackage.zip(staging, out, stop) }
            assertFalse(out.exists())
            calls = 0
            fails<CancellationException> { ExportPackage.copySingle(staging, out, stop) }
            assertFalse(out.exists())
        }
        staging.put("a\\b")
        fails<IllegalArgumentException> { ExportPackage.zip(staging, out) }
        assertFalse(out.exists())
    }

    private fun asset(name: String, size: Long = 3) = ExportAsset(name, AssetKind.File, name, "text/plain", size, AssetRequest.Workspace(name))

    @Test fun aFileThatCannotBeReadIsOnlyANote() = inFolder { root ->
        val reader = object : ExportAssetReader {
            override suspend fun open(asset: ExportAsset): InputStream? = when (asset.fileName) {
                "gone" -> null
                "denied" -> throw SecurityException("no")
                "breaks" -> object : InputStream() {
                    var left = 100_000
                    override fun read(): Int = if (left-- > 0) 1 else throw IOException("gone")
                }
                "grows" -> ByteArray(2_000).inputStream()
                else -> "abc".byteInputStream()
            }
        }
        val seen = mutableListOf<Int>()
        val assets = listOf(asset("gone"), asset("denied"), asset("breaks"), asset("ok"), asset("huge", 1_001), asset("grows"), asset("last"))
        val limit = AssetCopier(root, maxEach = 1_000, maxTotal = 10_000)
        val warnings = AssetCopier(root, maxEach = 1_000_000, maxTotal = 1_000_000).copy(assets.take(4), reader) { seen += it.done } + limit.copy(assets.drop(4), reader)
        assertEquals(
            listOf("gone" to "asset_missing", "denied" to "asset_unreadable", "breaks" to "asset_unreadable", "huge" to "asset_too_large", "grows" to "asset_too_large"),
            warnings.map { it.detail to it.code.wire },
        )
        assertEquals(listOf(0, 1, 2, 3), seen)
        assertEquals("No half file stays", listOf("last", "ok"), File(root, "assets").list()!!.sorted())
        val total = AssetCopier(File(root, "t"), maxEach = 10, maxTotal = 5).copy(listOf(asset("a"), asset("b"), asset("c")), reader)
        assertEquals(listOf("b", "c"), total.map { it.detail })
        assertTrue(total.all { it.code == ExportWarning.Code.AssetTotalTooLarge })
    }

    @Test fun aFileThatCannotBeWrittenEndsTheExport() = inFolder { root ->
        // A file where the folder should be: every write fails, as on a full phone.
        root.put("assets")
        fails<IOException> { runBlocking { AssetCopier(root, 10, 10).copy(listOf(asset("a")), FakeSource(emptyList())) } }
        val stop = object : ExportAssetReader { override suspend fun open(asset: ExportAsset) = throw CancellationException("x") }
        fails<CancellationException> { runBlocking { AssetCopier(File(root, "n"), 10, 10).copy(listOf(asset("a")), stop) } }
        if (File("/dev/full").exists()) {
            val folder = File(root, "full/assets").apply { mkdirs() }
            Files.createSymbolicLink(File(folder, "a").toPath(), File("/dev/full").toPath())
            fails<IOException> { runBlocking { AssetCopier(File(root, "full"), 10, 10).copy(listOf(asset("a")), FakeSource(emptyList())) } }
        }
    }
}
