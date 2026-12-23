package com.shlok.ezer.voice.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceCopyFitTest {
    private fun fits(max: Int): (String, String) -> Boolean = { s, t -> (s + t).length <= max }

    @Test fun shortTextIsUntouched() {
        assertEquals("hello." to "open", VoiceCopy.fitHeard("hello.", "open", fits(20)))
        assertEquals("" to "", VoiceCopy.fitHeard("", "", fits(0)))
    }

    @Test fun finishedSentencesAreDroppedFromTheFrontOneByOne() {
        val stable = "first sentence. second sentence! third sentence?"
        assertEquals("…second sentence! third sentence?" to "fourth", VoiceCopy.fitHeard(stable, "fourth", fits(39)))
        assertEquals("…third sentence?" to "fourth", VoiceCopy.fitHeard(stable, "fourth", fits(22)))
        assertEquals("…" to "fourth sentence", VoiceCopy.fitHeard(stable, "fourth sentence", fits(16)))
    }

    @Test fun aLongCurrentSentenceKeepsItsEnd() {
        assertEquals("…" to "efgh", VoiceCopy.fitHeard("done speaking.", "abcdefgh", fits(5)))
        assertEquals("…" to "", VoiceCopy.fitHeard("done speaking.", "abc", fits(1)))
    }

    @Test fun noSentenceBreakFallsBackToTheEnd() {
        assertEquals("…" to "DE", VoiceCopy.fitHeard("ABC,", "DE", fits(3)))
    }

    @Test fun latinSentencesBreakAfterPeriods() {
        assertEquals("…Second one." to " third", VoiceCopy.fitHeard("First one. Second one.", " third", fits(20)))
    }
}
