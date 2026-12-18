package com.shlok.ezer.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SseFramerTest {
    private fun frame(body: String): List<String> {
        val framer = SseFramer()
        val out = body.lineSequence().mapNotNull { framer.feed(it) }.toMutableList()
        framer.flush()?.let { out += it }
        return out
    }

    
    @Test fun blankDataEventsAreNotEmitted() {
        val body = "data: a\n\ndata:\n\ndata: \n\ndata:\ndata:\n\nevent: ping\ndata:  \n\ndata: b\n\ndata:"
        assertEquals(listOf("a", "b"), frame(body))
    }

    
    @Test fun onlyDataLinesWithContentCarryData() {
        val content = listOf("data: a", "data:  a", "data:{}", "data: [DONE]", "data:\t{}")
        val keepAlive = listOf("data:", "data: ", "data:  ", "data:\t", "", " ", ": OPENROUTER PROCESSING", "event: ping", "id: 7", "retry: 100")
        content.forEach { assertTrue("\"$it\" with content", SseFramer.carriesData(it)) }
        keepAlive.forEach { assertFalse("\"$it\" without content", SseFramer.carriesData(it)) }
    }

    @Test fun multiLineDataIsJoinedAndKept() {
        assertEquals(listOf("x\ny", "[DONE]"), frame("data: x\ndata: y\n\n: keep-alive\n\ndata: [DONE]\n\n"))
    }
}
