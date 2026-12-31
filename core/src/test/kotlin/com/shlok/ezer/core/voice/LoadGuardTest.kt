package com.shlok.ezer.core.voice

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LoadGuardTest {
    @get:Rule val folder = TemporaryFolder()
    private val file by lazy { File(folder.root, "note") }
    private fun guard(version: String = "1") = LoadGuard(file, version)

    /** What is left on the disk when the process ends inside the load. */
    private fun dies() {
        var left = ""
        guard().run { left = file.readText() }
        file.writeText(left)
    }

    @Test fun whatEndedTheAppTwiceIsNotTriedAgainUntilAnUpdate() {
        dies()
        assertFalse("once can be chance", guard().broken())
        dies()
        assertTrue(guard().broken())
        assertNull(guard().run { error("not tried") })
        assertFalse(guard("2").broken())
        assertEquals(7, guard("2").run { 7 })
        assertFalse("it works again", guard().broken())
    }

    @Test fun aLoadThatWorksOrThrowsLeavesNothingBehind() {
        repeat(3) { assertEquals(it, guard().run { it }) }
        repeat(3) { runCatching { guard().run { error("no") } } }
        assertFalse(file.exists())
        assertFalse(guard().broken())
    }

    @Test fun withoutTheNoteNothingIsTried() {
        val nowhere = LoadGuard(File(folder.root, "missing/note"), "1")
        assertNull(nowhere.run { error("not tried") })
    }

    /** The library ends the app for a piece that it does not know. */
    @Test fun theModelKnowsEveryPieceItCanBeGiven() {
        val wake = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "voice/src/main/assets/wake") }.first(File::isDirectory)
        val known = File(wake, "tokens.txt").readLines().filter(String::isNotBlank).map { it.substringBeforeLast(' ') }.toSet()
        val pieces = checkNotNull(WakePhrase::class.java.getResourceAsStream("/wake/pieces.txt")).bufferedReader().readLines().filter(String::isNotBlank).map { it.substringBeforeLast(' ') }
        assertEquals(emptyList<String>(), pieces.filter { it !in known })
        assertEquals(emptyList<String>(), File(wake, "keywords.txt").readText().split(' ', '\n').filter { it.isNotBlank() && it !in known })
        for (phrase in listOf("Hey Ezer", "Jarvis", "Okay Jarvis", "Hey Zoë", "Hey Xqz")) assertEquals(phrase, emptyList<String>(), checkNotNull(WakePhrase.lines(phrase)).split(' ', '\n').filter { it !in known })
    }
}
