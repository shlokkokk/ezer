package com.shlok.ezer.core.learn.replay

import com.shlok.ezer.core.engine.replay.RouteChoice
import com.shlok.ezer.core.engine.replay.RouteMatcher
import com.shlok.ezer.core.engine.replay.Slots

import com.shlok.ezer.core.miniapp.PageValues
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RouteSlotsTest {
    private fun route(template: String, slots: Int) = Route("r", template, slots, emptyList(), emptyMap(), emptyList(), lastUsedMs = 0)

    @Test fun bindsExactOriginalTextAndOutOfOrderSlotNumbers() {
        assertEquals(listOf("hello world", "Sam Wise"),
            Slots.read(route("Message {2} saying {1}", 2), "Message Sam Wise saying hello world"))
        assertEquals(emptyList<String>(), Slots.read(route("Open Settings", 0), "Open  Settings"))
    }

    @Test fun preservesLeadingAndTrailingWhitespaceInsideOriginalParameterSpans() {
        val content = "    indented\n"
        assertEquals(listOf(content), Slots.read(route("Write the following into Notes: {1}", 1),
            "Write the following into Notes: $content"))
        assertEquals(listOf("\n  hello world\n", "Alex Chen"), Slots.read(route("Send {2} \"{1}\"", 2),
            "Send Alex Chen \"\n  hello world\n\""))
        assertEquals(listOf("  hello  "), Slots.read(route("Write {1} then save", 1), "Write   hello   then save"))
    }

    @Test fun changedWhitespaceInFixedSegmentsFallsBackInsteadOfGuessingBoundaries() {
        assertNull(Slots.read(route("Write  in Notes: {1}", 1), "Write in Notes: content"))
        assertNull(Slots.read(route("Write {1} then  save", 1), "Write content then save"))
        assertNull(Slots.read(route("Write {1} {2}", 2), "Write content other"))
    }

    @Test fun ambiguousBoundariesAndRepeatedValuesAreNotGuessed() {
        assertNull(Slots.read(route("Message {1} saying {2}", 2), "Message Alex Chen saying Message Sam Lee saying hello"))
        assertNull(Slots.read(route("Message {1} saying {2}", 2), "Message hi saying hi"))
        assertNull(Slots.read(route("Write {1}{2}", 2), "Write ABC"))
        assertNull(Slots.read(route("Write {1} then {1}", 1), "Write A then A"))
    }

    @Test fun rejectsMissingBoundariesExtraInstructionsAndExcessiveSearch() {
        assertNull(Slots.read(route("Open Settings", 0), "Open Settings and turn off Bluetooth"))
        assertNull(Slots.read(route("Write {1} then save", 1), "Write content then save and delete"))
        assertNull(Slots.read(route("Write {1}", 1), "Write"))
        assertNull(Slots.read(route("Write {1}", 1), "Write" + "a".repeat(8_001)))
        assertNull(Slots.read(route("Write {1} then {2} save", 2), "Write content" + " then".repeat(200)))
    }

    
    @Test fun pageValueMarksDoNotBreakMatching() {
        val typed = route("Search {1}", 1)
        val asked = "Search " + PageValues.mark("banana")
        assertEquals(listOf("banana"), Slots.read(typed, asked))
        assertTrue(Slots.fits(typed, listOf("banana"), asked))
        val old = route("Search " + PageValues.OPEN + "{1}" + PageValues.CLOSE, 1)
        assertEquals(listOf("apple"), Slots.read(old, "Search apple"))
        assertTrue(Slots.fits(old, listOf("apple"), "Search apple"))
    }
}
