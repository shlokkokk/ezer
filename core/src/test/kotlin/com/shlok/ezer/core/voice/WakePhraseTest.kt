package com.shlok.ezer.core.voice

import com.shlok.ezer.core.voice.WakePhrase.Quality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WakePhraseTest {
    /** Taken from the model's own tool, so the pieces are the ones it was trained with. */
    @Test fun wordsAreCutLikeTheModelWants() {
        for ((words, pieces) in mapOf(
            "HEY EZER" to "▁HE Y ▁E Z ER", "HEY JARVIS" to "▁HE Y ▁JA R VI S", "OKAY COMPUTER" to "▁OKAY ▁COMP U TER",
            "LOOK" to "▁LOOK", "REMINDERS" to "▁RE M IN DER S", "O'BRIEN" to "▁O ' B RI EN", "SHOULD COMES" to "▁SHOULD ▁COME S", "XQZ" to "▁ X Q Z",
        )) assertEquals(pieces, WakePhrase.pieces(words)!!.joinToString(" "))
    }

    @Test fun anyNameWorks() {
        assertEquals("▁JA R VI S", WakePhrase.lines("Jarvis"))
        assertEquals("▁HE Y ▁JA R VI S", WakePhrase.lines("  hey,  JARVIS! "))
        assertEquals(WakePhrase.lines("Hey Zoe"), WakePhrase.lines("Hey Zoë"))
        assertTrue("said like easer too", WakePhrase.lines("Hey Ezer")!!.lines().size > 1)
    }

    @Test fun theUserHearsWhatIsWrongWithAPhrase() {
        val said = mapOf(
            "Hey Ezer" to Quality.Good, "Okay computer" to Quality.Good, "Max" to Quality.Short, "Hey Bo" to Quality.Short, " " to Quality.Empty,
            "x".repeat(41) to Quality.Long, "Hey 7" to Quality.Letters, "हे एज़र" to Quality.Letters, "!!" to Quality.Letters,
        )
        assertEquals(said, said.mapValues { WakePhrase.quality(it.key) })
        assertNull(WakePhrase.lines("हे एज़र"))
        assertFalse(WakePhrase.usable(""))
    }

    @Test fun anEmojiIsNeverLeftOutInSilence() {
        assertEquals(WakePhrase.Quality.Letters, WakePhrase.quality("Hey 🦊"))
        assertEquals("Nova", WakePhrase.words("Nova 👩‍🚀"))
        assertEquals("Zoë's", WakePhrase.words("Zoë's"))
    }

    /** The answers of the real model to made-up voices. */
    @Test fun aloneTheNameIsNotTwoCommonWords() {
        assertTrue("▁HE Y ▁AS ▁HER" in checkNotNull(WakePhrase.lines("Hey Ezer")).lines())
        assertTrue("▁AS ▁HER" !in checkNotNull(WakePhrase.lines("Ezer")).lines())
    }

    @Test fun ownWordsAreRecognised() {
        assertTrue(WakePhrase.within("Hey Ezer", "Just say \"Hey, Ezer\" to start."))
        assertFalse(WakePhrase.within("Hey Ezer", "They ezer"))
        assertFalse(WakePhrase.within("", "anything"))
    }
}
