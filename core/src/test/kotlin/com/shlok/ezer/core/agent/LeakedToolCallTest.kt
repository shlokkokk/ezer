package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.say.LeakedToolCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LeakedToolCallTest {
    private val tools = listOf("wait", "find", "ask_user", "web_read_page", "phone_observe")

    
    @Test fun xmlStyleCallIsFound() {
        val text = "<tool_call>\n<function=ask_user>\n<parameter=question>\nLet me confirm first: do you want to open an account, or learn about the opening auction?\n</parameter>\n</function>\n</tool_call>"
        assertEquals("ask_user", LeakedToolCall.find(text, tools))
    }

    @Test fun jsonStyleCallIsFound() {
        val text = "<tool_call>\n{\"name\": \"web_read_page\", \"arguments\": {}}\n</tool_call>"
        assertEquals("web_read_page", LeakedToolCall.find(text, tools))
    }

    @Test fun otherMarkersAreFound() {
        assertEquals("phone_observe", LeakedToolCall.find("[TOOL_CALLS][{\"name\": \"phone_observe\", \"arguments\": {}}]", tools))
        assertEquals("phone_observe", LeakedToolCall.find("<|tool_calls_begin|><|tool_call_begin|>function<|tool_sep|>phone_observe", tools))
    }

    
    @Test fun markupWithoutAKnownToolIsNotALeak() {
        assertNull(LeakedToolCall.find("Some models wrap tool calls in `<tool_call>`, with `<function=name>` inside.", tools))
    }

    
    @Test fun toolNameWithoutMarkupIsNotALeak() {
        assertNull(LeakedToolCall.find("I looked at the screen with phone_observe; the Android version is 14.", tools))
    }

    
    @Test fun toolNameIsTakenAfterTheMarker() {
        val text = "Wait, let me find the page first.\n<tool_call>\n<function=web_read_page>\n</function>\n</tool_call>"
        assertEquals("web_read_page", LeakedToolCall.find(text, tools))
    }

    
    @Test fun defaultApiInlineCallIsCaughtUnlessQuoted() {
        val raw = """<default_api:phone_launch_appKraken data-reason="Open Android Settings" package="com.android.settings"/>"""
        assertEquals("phone_launch_appKraken", LeakedToolCall.unknown(raw))
        assertNull(LeakedToolCall.unknown("Quoted example: `$raw`"))
    }

    @Test fun toolNameMustBeAWholeWord() {
        assertNull(LeakedToolCall.find("<tool_call>{\"name\": \"ask_user_later\"}</tool_call>", tools))
        assertNull(LeakedToolCall.find("<tool_call>{\"name\": \"my_ask_user\"}</tool_call>", tools))
    }

    @Test
    fun aCallWrittenWithoutBracketsIsFound() {
        val raw = "call:default_api:run_command{command:python3 -c \"print(1)\"}"
        assertEquals("run_command", LeakedToolCall.unknown(raw))
        assertEquals("run_command", LeakedToolCall.unknown("print(default_api.run_command(command='ls'))"))
        assertEquals(null, LeakedToolCall.unknown("Write `call:default_api:run_command` in your file."))
        assertEquals(null, LeakedToolCall.unknown("The default_api module is documented here."))
    }

    @Test
    fun aDraftEndsWhereACallBegins() {
        assertEquals("One moment. ", LeakedToolCall.beforeCall("One moment. call:default_api:run_command{comm"))
        assertEquals("Write `<tool_call>` there.", LeakedToolCall.beforeCall("Write `<tool_call>` there."))
        assertEquals("Hello", LeakedToolCall.beforeCall("Hello"))
    }
}
