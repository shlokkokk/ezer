package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.say.LeakedToolCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LeakedToolCallQuoteTest {
    private val tools = listOf("phone_observe")
    private val call = "<tool_call>{\"name\": \"phone_observe\"}</tool_call>"

    @Test fun aCallQuotedAsCodeIsAnAnswer() {
        assertNull(LeakedToolCall.find("The page says:\n```\n$call\n```", tools))
        assertNull(LeakedToolCall.find("The page says `$call`.", tools))
        assertEquals("phone_observe", LeakedToolCall.find("```\ncode\n```\n$call", tools))
    }

    @Test fun aCompleteCallOfAToolThatDoesNotExistIsNoAnswer() {
        val made = "<tool_call>{\"name\": \"phone_dance\"}</tool_call>"
        assertEquals("phone_dance", LeakedToolCall.unknown("Let me try.\n$made"))
        assertNull(LeakedToolCall.unknown("The page says `$made`."))
        assertNull(LeakedToolCall.unknown("Some models write <tool_call> before a call."))
    }

    @Test fun aCallInTheMarkupOfDeepSeekIsFound() {
        assertEquals("phone_observe", LeakedToolCall.find("<\uFF5CDSML\uFF5Cinvoke name=\"phone_observe\"></\uFF5CDSML\uFF5Cinvoke>", tools))
    }
}
