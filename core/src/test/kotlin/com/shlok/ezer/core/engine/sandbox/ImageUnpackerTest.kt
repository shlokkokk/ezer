package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.cap.sandbox.RootfsExtractor
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.PosixFilePermissions
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImageUnpackerTest {
    @get:Rule val tmp = TemporaryFolder()
    private var n = 0
    private fun fresh() = File(tmp.root, "case${n++}/image")
    private fun unpack(t: TarFixture, into: File = fresh(), max: Long = 1000, entries: Int = 100) = ImageUnpacker.unpack(t.bytes().inputStream(), into, max, entries)
    private fun refused(t: TarFixture, max: Long = 1000, entries: Int = 100): File {
        val into = fresh()
        assertThrows(UnsafeImageException::class.java) { unpack(t, into, max, entries) }
        assertEquals(listOf("image"), into.parentFile.list()!!.toList())
        return into
    }
    private fun modeOf(f: File) = PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath(), NOFOLLOW_LINKS))

    @Test fun filesFoldersAndLinksArrive() {
        val into = fresh()
        val r = unpack(TarFixture().folder("./").folder("bin").file("bin/sh", "hello", 493).link("bin/bash", "/bin/sh").link("up", "../../x").hard("copy", "bin/sh").entry("dev/null", '3').file("deep/er/a"), into)
        assertEquals("hello", File(into, "bin/sh").readText())
        assertEquals("rwxr-xr-x", modeOf(File(into, "bin/sh")))
        assertEquals("/bin/sh", Files.readSymbolicLink(File(into, "bin/bash").toPath()).toString())
        assertEquals("../../x", Files.readSymbolicLink(File(into, "up").toPath()).toString())
        assertEquals("hello", File(into, "copy").readText())
        assertEquals(listOf(2, 1, 2, 1), listOf(r.files, r.dirs, r.symlinks, r.hardlinksCopied))
        assertEquals(listOf("dev/null"), r.skipped)
    }

    @Test fun nothingLeavesTheFolder() {
        refused(TarFixture().file("/etc/passwd"))
        refused(TarFixture().file("../evil"))
        refused(TarFixture().file("a/../../evil"))
        refused(TarFixture().link("out", "../..").file("out/evil"))
        refused(TarFixture().link("out", "/tmp").folder("out/evil"))
        refused(TarFixture().link("out", "..").hard("copy", "out/x"))
        refused(TarFixture().hard("copy", "../x"))
        refused(TarFixture().hard("copy", "/etc/passwd"))
        refused(TarFixture().pax("path" to "../evil").file("ok"))
        refused(TarFixture().gnuName("/evil").file("ok"))
        refused(TarFixture().pax("path" to "a\u0000b").file("ok"))
    }

    @Test fun aFileOrFolderOverALinkReplacesTheLink() {
        val into = fresh()
        val outside = File(into.parentFile, "outside").apply { parentFile.mkdirs(); writeText("safe") }
        unpack(TarFixture().link("a", "../outside").file("a", "new").link("d", "..").folder("d").file("d/in"), into)
        assertEquals("safe", outside.readText())
        assertEquals("new", File(into, "a").readText())
        assertTrue(File(into, "d/in").isFile)
        assertFalse(File(into.parentFile, "in").exists())
    }

    @Test fun aHardLinkToALinkCopiesTheLinkAndOneToItselfKeepsTheFile() {
        val into = fresh()
        unpack(TarFixture().link("l", "nowhere").hard("m", "l").file("f", "body").hard("f", "f"), into)
        assertEquals("nowhere", Files.readSymbolicLink(File(into, "m").toPath()).toString())
        assertEquals("body", File(into, "f").readText())
        assertEquals(listOf("null", "a"), unpack(TarFixture().entry("null", '3').hard("a", "null")).skipped)
        assertEquals(listOf("a/b", "c"), unpack(TarFixture().file("a").entry("a/b", '3').hard("c", "a/b")).skipped)
        assertEquals(listOf("a"), unpack(TarFixture().folder("d").hard("a", "d")).skipped)
    }

    @Test fun theLimitsHoldExactly() {
        unpack(TarFixture().file("a", "12345"), max = 5)
        refused(TarFixture().file("a", "123456"), max = 5)
        unpack(TarFixture().file("a", "12345").hard("b", "a"), max = 10)
        refused(TarFixture().file("a", "12345").hard("b", "a"), max = 9)
        unpack(TarFixture().file("a").file("b"), entries = 2)
        refused(TarFixture().file("a").file("b").file("c"), entries = 2)
        refused(TarFixture().entry("a", '0', size = 8_000_000_000), max = 1000)
    }

    @Test fun onlyPlainRightsAndTheOwnerCanAlwaysWork() {
        val into = fresh()
        unpack(TarFixture().file("suid", mode = 2541).file("locked", mode = 0).folder("shut", mode = 0).file("shut/in"), into)
        assertEquals("rwxr-xr-x", modeOf(File(into, "suid")))
        assertEquals("rw-------", modeOf(File(into, "locked")))
        assertEquals("rwx------", modeOf(File(into, "shut")))
    }

    @Test fun longNamesOfAllThreeKindsArrive() {
        val into = fresh()
        val long = "d/".repeat(60) + "ä.txt"
        unpack(TarFixture().gnuName(long).file("short", "gnu").pax("path" to "p/$long", "mtime" to "1.5").file("short", "pax").entry("name", '0', "u".toByteArray(), prefix = "some/prefix")
            .pax("linkpath" to "t".repeat(150)).link("l", "short").gnuName("k".repeat(150), 'K').link("k", "short").pax("comment" to "c", type = 'g').file("plain"), into)
        assertEquals("gnu", File(into, long).readText())
        assertEquals("pax", File(into, "p/$long").readText())
        assertEquals("u", File(into, "some/prefix/name").readText())
        assertEquals("t".repeat(150), Files.readSymbolicLink(File(into, "l").toPath()).toString())
        assertEquals("k".repeat(150), Files.readSymbolicLink(File(into, "k").toPath()).toString())
        assertTrue(File(into, "plain").isFile)
        assertFalse(File(into, "short").exists())
    }

    @Test fun brokenArchivesSaySo() {
        val good = TarFixture().file("a", "x".repeat(600)).open()
        assertThrows(EOFException::class.java) { ImageUnpacker.unpack(good.copyOf(700).inputStream(), fresh()) }
        assertThrows(EOFException::class.java) { ImageUnpacker.unpack(good.copyOf(300).inputStream(), fresh()) }
        assertThrows(IOException::class.java) { ImageUnpacker.unpack(good.also { it[3] = 9 }.inputStream(), fresh()) }
        assertThrows(IOException::class.java) { ImageUnpacker.unpack(TarFixture().entry("p", 'x', "99 path=a\n".toByteArray()).file("a").bytes().inputStream(), fresh()) }
        assertThrows(UnsafeImageException::class.java) { ImageUnpacker.unpack(TarFixture().entry("p", 'x', size = 1L shl 21).bytes().inputStream(), fresh()) }
        val endless = TarFixture().apply { repeat(50) { pax("a" to "b") } }.file("a")
        assertThrows(UnsafeImageException::class.java) { unpack(endless) }
    }

    @Test fun manySkippedNamesAreCountedButNotAllListed() {
        val r = unpack(TarFixture().apply { repeat(1005) { entry("dev$it", '6') } }, entries = 2000)
        assertEquals(1000, r.skipped.size)
        assertEquals(1005, r.skippedTotal)
    }

    @Test fun deletingRemovesLinksButNotWhatTheyPointTo() {
        val top = fresh().apply { mkdirs() }
        val outside = File(top.parentFile, "keep").apply { mkdirs(); File(this, "f").writeText("safe") }
        Files.createSymbolicLink(File(top, "l").toPath(), outside.toPath())
        var deep = top
        repeat(300) { deep = File(deep, "d") }
        deep.mkdirs(); File(deep, "f").writeText("x")
        File(top, "shut").apply { mkdirs(); File(this, "f").writeText("x"); setExecutable(false); setReadable(false) }
        ImageUnpacker.deleteTree(top)
        assertFalse(top.exists())
        assertEquals("safe", File(outside, "f").readText())
        ImageUnpacker.deleteTree(top)
    }

    @Test fun oldAndNewMakeTheSameTree() {
        val random = Random(7)
        repeat(400) { round ->
            val t = TarFixture()
            fun name() = List(random.nextInt(1, 4)) { listOf("a", "b", "c", ".", "a").random(random) }.joinToString("/")
            repeat(random.nextInt(1, 12)) {
                when (random.nextInt(8)) {
                    0, 1, 2 -> t.file(name(), "t".repeat(random.nextInt(0, 900)), random.nextInt(0, 512))
                    3 -> t.folder(name() + "/", random.nextInt(0, 512))
                    4 -> t.link(name(), listOf("a", "../b", "/nowhere/at/all", "..").random(random))
                    5 -> t.hard(name(), name())
                    6 -> t.entry(name(), "3467".random(random))
                    else -> t.pax("path" to name()).file("z")
                }
            }
            val old = fresh(); val new = fresh()
            val a = runCatching { RootfsExtractor.extractTar(t.bytes().inputStream(), old, 3000, 50) }
            val b = runCatching { ImageUnpacker.unpack(t.bytes().inputStream(), new, 3000, 50) }
            // The old one stops with a bare system error where a link replaced the folder it was about to use.
            if (a.exceptionOrNull() is NoSuchFileException && b.isSuccess) return@repeat
            assertEquals("round $round old=$a new=$b", a.isSuccess, b.isSuccess)
            if (a.isSuccess) {
                assertEquals("round $round", a.getOrThrow().let { it.copy(skipped = it.skipped.map(::clean)) }.toString().substringAfter("("), b.getOrThrow().toString().substringAfter("("))
                assertEquals("round $round", tree(old), tree(new))
            }
        }
    }

    /** The old report keeps the dots of a name. */
    private fun clean(name: String) = name.split('/').filter { it != "." }.joinToString("/")

    private fun tree(top: File): List<String> = Files.walk(top.toPath()).use { all ->
        all.map { p ->
            val what = if (Files.isSymbolicLink(p)) "-> " + Files.readSymbolicLink(p) else modeOf(p.toFile()) + if (Files.isRegularFile(p)) p.toFile().readText() else ""
            "${top.toPath().relativize(p)} $what"
        }.sorted().toList()
    }.filterNot { it.startsWith(" ") }
}
