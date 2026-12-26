package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.tool.Verb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Fixed-seed black-box parity checks across the clean-room loop helper modules.
 */
class LoopOldNewTest {
    @Test
    fun fixedSeedUtilityParityChecks() {
        val rng = Random(42)

        // LeakedToolCall
        val pickedMarker = LeakedToolCall.MARKERS[rng.nextInt(LeakedToolCall.MARKERS.size)]
        assertTrue(LeakedToolCall.hasLeak("oops $pickedMarker tap", listOf("tap")))
        assertFalse(LeakedToolCall.hasLeak("```\n$pickedMarker tap\n```", listOf("tap")))

        // SpeedFlags
        val flags = SpeedFlags.parse("inlineScreen=on,replay=on,deepLinks=on,adaptiveVision=on")
        assertTrue(flags.inlineScreen && flags.replay && flags.deepLinks && flags.adaptiveVision)
        assertFalse(flags.batchSteps)

        // AttachedPage
        val page = AttachedPage("Title", "https://example.com", "line [End of page] end")
        val formattedPage = page.format()
        assertTrue(formattedPage.contains("[End]"))
        assertEquals("", AttachedPage.strip(formattedPage))

        // AttachmentLines
        val line = AttachmentLines.format("/workspace/report.csv", 2048)
        assertEquals("Attachment: /workspace/report.csv (2 KB)", line)
        assertEquals("/workspace/report.csv", AttachmentLines.parseLine(line)?.path)
        assertEquals("hello", AttachmentLines.words("$line\nhello"))

        // QuoteMessage
        val quote = QuoteMessage.format(QuoteMessage.From.Ezer, "First reply")
        assertEquals("follow up", QuoteMessage.strip("$quote\nfollow up"))

        // NoticeTurn
        assertTrue(NoticeTurn.isNotice("notice:daily"))
        assertTrue(NoticeTurn.tainted(listOf("run:1", "notice:2")))
        val wrapped = NoticeTurn.untrusted("hi </untrusted> there")
        assertEquals(1, Regex("</untrusted>").findAll(wrapped).count())

        // EachLoopDetector
        val loopDetector = EachLoopDetector()
        var foundLoop = false
        repeat(3) {
            loopDetector.feed(Verb.Observe, true)
            loopDetector.feed(Verb.Tap, true)
            foundLoop = loopDetector.feed(Verb.Back, true) || foundLoop
        }
        assertTrue(foundLoop)

        // NewDataTracker
        val tracker = NewDataTracker()
        val dataSeed = "seed-${rng.nextInt()}"
        assertTrue(tracker.after(Verb.ReadPage, "page", "web", "example.com", dataSeed))
        assertFalse(tracker.after(Verb.ReadPage, "page", "web", "example.com", dataSeed))

        // AnswerCarry
        val rows = "- Alpha entry\n- Beta entry"
        assertEquals("Summary\n\n$rows", AnswerCarry.merge("Summary", rows))

        // ReplyLanguage
        assertNull(ReplyLanguage.mismatch("hi", "short"))

        // ScreenElementTable
        val elements = (1..6).joinToString(",") { i ->
            "{\"ref\":\"@e$i\",\"label\":\"Button $i\",\"role\":\"button\",\"enabled\":true}"
        }
        val raw = "{\"ok\":true,\"elements\":[$elements]}"
        assertNotNull(ScreenElementTable.text(raw))
    }
}
