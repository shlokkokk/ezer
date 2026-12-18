package com.shlok.ezer.core.learn.replay

import com.shlok.ezer.core.miniapp.PageValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RouteSlotsTest {
    private fun route(template: String, slots: Int) = Route("r", template, slots, emptyList(), emptyMap(), emptyList(), lastUsedMs = 0)

    @Test fun bindsExactOriginalTextAndOutOfOrderSlotNumbers() {
        assertEquals(listOf("hello world", "Sam Wise"),
            RouteSlots.extract(route("Message {2} saying {1}", 2), "Message Sam Wise saying hello world"))
        assertEquals(emptyList<String>(), RouteSlots.extract(route("Open Settings", 0), "Open  Settings"))
    }

    @Test fun preservesLeadingAndTrailingWhitespaceInsideOriginalParameterSpans() {
        val content = "    indented\n"
        assertEquals(listOf(content), RouteSlots.extract(route("Write the following into Notes: {1}", 1),
            "Write the following into Notes: $content"))
        assertEquals(listOf("\n  hello world\n", "Alex Chen"), RouteSlots.extract(route("Send {2} \"{1}\"", 2),
            "Send Alex Chen \"\n  hello world\n\""))
        assertEquals(listOf("  hello  "), RouteSlots.extract(route("Write {1} then save", 1), "Write   hello   then save"))
    }

    @Test fun changedWhitespaceInFixedSegmentsFallsBackInsteadOfGuessingBoundaries() {
        assertNull(RouteSlots.extract(route("Write  in Notes: {1}", 1), "Write in Notes: content"))
        assertNull(RouteSlots.extract(route("Write {1} then  save", 1), "Write content then save"))
        assertNull(RouteSlots.extract(route("Write {1} {2}", 2), "Write content other"))
    }

    @Test fun ambiguousBoundariesAndRepeatedValuesAreNotGuessed() {
        assertNull(RouteSlots.extract(route("Message {1} saying {2}", 2), "Message Alex Chen saying Message Sam Lee saying hello"))
        assertNull(RouteSlots.extract(route("Message {1} saying {2}", 2), "Message hi saying hi"))
        assertNull(RouteSlots.extract(route("Write {1}{2}", 2), "Write ABC"))
        assertNull(RouteSlots.extract(route("Write {1} then {1}", 1), "Write A then A"))
    }

    @Test fun rejectsMissingBoundariesExtraInstructionsAndExcessiveSearch() {
        assertNull(RouteSlots.extract(route("Open Settings", 0), "Open Settings and turn off Bluetooth"))
        assertNull(RouteSlots.extract(route("Write {1} then save", 1), "Write content then save and delete"))
        assertNull(RouteSlots.extract(route("Write {1}", 1), "Write"))
        assertNull(RouteSlots.extract(route("Write {1}", 1), "Write" + "a".repeat(8_001)))
        assertNull(RouteSlots.extract(route("Write {1} then {2} save", 2), "Write content" + " then".repeat(200)))
    }

    
    @Test fun pageValueMarksDoNotBreakMatching() {
        val typed = route("Search {1}", 1)
        val asked = "Search " + PageValues.mark("banana")
        assertEquals(listOf("banana"), RouteSlots.extract(typed, asked))
        assertEquals(RouteChoice(typed, listOf("banana")), RouteMatcher.validated(typed, listOf("banana"), asked))
        val old = route("Search " + PageValues.OPEN + "{1}" + PageValues.CLOSE, 1)
        assertEquals(listOf("apple"), RouteSlots.extract(old, "Search apple"))
        assertEquals(RouteChoice(old, listOf("apple")), RouteMatcher.validated(old, listOf("apple"), "Search apple"))
    }
}
