package com.shlok.ezer.core.voice

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NothingSaidTest {
    private fun sound(ms: Int, room: Int, vararg said: Triple<Int, Int, Int>): ShortArray {
        val random = Random(3)
        val out = ShortArray(16 * ms) { random.nextInt(-room, room + 1).toShort() }
        for ((at, long, loud) in said) for (i in 16 * at until 16 * (at + long)) out[i] = (out[i] + random.nextInt(-loud, loud + 1)).toShort()
        return out
    }

    @Test fun aQuietRoomIsSilent() {
        assertTrue(NothingSaid.silent(ShortArray(16_000)))
        assertTrue(NothingSaid.silent(sound(8_000, 30)))
        assertTrue("a fan", NothingSaid.silent(sound(8_000, 400)))
        assertTrue("a knock on the table", NothingSaid.silent(sound(4_000, 40, Triple(1_000, 60, 9_000))))
    }

    @Test fun softAndShortWordsAreNot() {
        assertFalse(NothingSaid.silent(sound(3_000, 30, Triple(1_000, 300, 200))))
        assertFalse("over a fan", NothingSaid.silent(sound(3_000, 200, Triple(1_000, 300, 700))))
        assertFalse("no pause at all", NothingSaid.silent(sound(1_000, 30, Triple(0, 1_000, 2_000))))
    }

    @Test fun linesNobodySaidAreDropped() {
        for (line in listOf(
            "Subtitles by the Amara.org community", "Untertitel der Amara.org-Community", "Sous-titres réalisés par la communauté d'Amara.org",
            "Subtítulos realizados por la comunidad de Amara.org", "Thanks for watching!", "Thank you so much for watching.", "Transcription by CastingWords",
            "Please subscribe to my channel.", "[BLANK_AUDIO]", "(silence)", "  ", ".", "...", "…", " . ", "?!", "-", "♪", "।",
        )) assertEquals(line, "", NothingSaid.clean(line))
        assertEquals("Send hello.", NothingSaid.clean("Send hello. Subtitles by the Amara.org community"))
    }

    @Test fun whatWasSaidStays() {
        for (line in listOf(
            "Open amara.org in the browser.", "Tell her thank you for watching the kids.", "Turn on subtitles", "Play music", "Thank you.",
            "Send 3.5 km. Then call Sam!", "Subscribe me to the newsletter", "7", "हाँ।", "好。",
        )) assertEquals(line, NothingSaid.clean(line))
    }
}
