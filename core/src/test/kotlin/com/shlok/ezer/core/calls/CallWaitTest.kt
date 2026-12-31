package com.shlok.ezer.core.calls

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CallWaitTest {
    private class Port(val states: List<JsonObject>) : PhoneCallPort {
        var looks = 0
        override suspend fun state() = states[looks.coerceAtMost(states.lastIndex)].also { looks++ }
        override suspend fun dial(number: String, simId: String?, task: PhoneCallTask?, ownerConversationId: String?) = JsonObject(emptyMap())
        override suspend fun answer(callId: String) = JsonObject(emptyMap())
        override suspend fun hangup(callId: String) = JsonObject(emptyMap())
        override suspend fun takeover() = JsonObject(emptyMap())
    }

    private val ringing = buildJsonObject { put("call_id", "a") }
    private val ending = buildJsonObject { put("ending", true) }
    private val over = buildJsonObject { put("last_call", "x") }

    @Test
    fun waitsUntilTheCallIsReallyOver() = runTest {
        assertEquals(over, Port(listOf(ringing, ringing, ending, over)).stateAfter(60))
        assertEquals(3_000L, currentTime)
    }

    @Test
    fun givesTheStateThereIsWhenTheTimeIsUp() = runTest {
        assertEquals(ringing, Port(listOf(ringing)).stateAfter(5))
        assertTrue(currentTime <= 5_000)
    }

    @Test
    fun withoutACallItAnswersAtOnce() = runTest {
        assertEquals(over, Port(listOf(over)).stateAfter(60))
        assertEquals(0L, currentTime)
    }
}
