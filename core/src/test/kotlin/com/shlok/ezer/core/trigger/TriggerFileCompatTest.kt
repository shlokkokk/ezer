package com.shlok.ezer.core.trigger

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class TriggerFileCompatTest {
    @Test fun oldTriggerFileStillLoads() {
        val old = """{"triggers":[{"id":"t1","threadId":"th","goal":"Check the weather","nextAtMs":1000,"intervalMs":60000}],""" +
            """"windows":[{"triggerId":"t1","dueAtMs":1000,"claimedAtMs":1000,"state":"Delivered"}]}"""
        val snapshot = Json.decodeFromString(TriggerSnapshot.serializer(), old)
        val t = snapshot.triggers.single()
        assertEquals("Check the weather", t.goal)
        assertNull(t.miniappId)
        assertNull(t.miniappFeed)
        val written = Json.encodeToString(TriggerSnapshot.serializer(), snapshot)
        assertFalse(written, written.contains("miniapp"))
        assertEquals(snapshot, Json.decodeFromString(TriggerSnapshot.serializer(), written))
    }

    @Test fun miniappFieldsRoundTrip() {
        val t = TriggerDefinition("t1", "th", "Note the price", 1000, intervalMs = 60_000, miniappId = "ledger-1a2b", miniappFeed = "bank")
        val back = Json.decodeFromString(TriggerDefinition.serializer(), Json.encodeToString(TriggerDefinition.serializer(), t))
        assertEquals(t, back)
    }
}
