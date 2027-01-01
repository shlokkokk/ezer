package com.shlok.ezer.voice

import com.shlok.ezer.core.model.KeyRejection
import com.shlok.ezer.voice.model.liveKeyRejection
import com.shlok.ezer.voice.model.VoiceModelError
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RealtimeDialectTest {
    private fun settings(dialect: RealtimeDialect) = Json.parseToJsonElement(
        OpenAiCallProtocol.configure(LiveVoiceConfig("hi", "eve", "the-model"), dialect.transcriptionModel, dialect),
    ).jsonObject.getValue("session").jsonObject

    private fun JsonObject.under(vararg path: String): JsonObject = path.fold(this) { at, name -> at.getValue(name).jsonObject }

    @Test fun `the address tells the service`() {
        assertEquals(RealtimeDialect.OpenAi, RealtimeDialect.at(OpenAiCallProtocol.ENDPOINT))
        assertEquals(RealtimeDialect.Xai, RealtimeDialect.at(RealtimeDialect.XAI_ENDPOINT))
        assertEquals(RealtimeDialect.Inworld, RealtimeDialect.at(RealtimeDialect.INWORLD_ENDPOINT))
        assertEquals(RealtimeDialect.Azure, RealtimeDialect.at("wss://mine.openai.azure.com/openai/v1/realtime"))
        assertEquals(RealtimeDialect.Compatible, RealtimeDialect.at("wss://10.0.0.2:8080/v1/realtime"))
        assertEquals(RealtimeDialect.Compatible, RealtimeDialect.at("wss://api.x.ai.example.com/v1/realtime"))
    }

    @Test fun `each service gets its key in its own header`() {
        assertEquals("Authorization" to "Bearer k", RealtimeDialect.Xai.authorization("k"))
        assertEquals("Authorization" to "Basic k", RealtimeDialect.Inworld.authorization("k"))
        assertEquals("api-key" to "k", RealtimeDialect.Azure.authorization("k"))
    }

    @Test fun `voice and model stand where the service looks for them`() {
        val xai = settings(RealtimeDialect.Xai)
        assertEquals("eve", xai.getValue("voice").jsonPrimitive.content)
        assertTrue("turn_detection" in xai && "voice" !in xai.under("audio", "output") && "turn_detection" !in xai.under("audio", "input"))
        val plain = settings(RealtimeDialect.OpenAi)
        assertEquals("eve", plain.under("audio", "output").getValue("voice").jsonPrimitive.content)
        assertTrue("voice" !in plain && "model" !in plain)
        assertEquals("the-model", settings(RealtimeDialect.Inworld).getValue("model").jsonPrimitive.content)
        val address = OpenAiCallProtocol.url(RealtimeDialect.INWORLD_ENDPOINT, "the-model")
        assertEquals("realtime", address.queryParameter("protocol"))
        assertNull(address.queryParameter("model"))
        assertTrue(address.queryParameter("key")!!.startsWith("ezer-"))
    }

    @Test fun `calls that are only announced are not lost and listed ones are not doubled`() {
        fun json(text: String) = Json.parseToJsonElement(text).jsonObject
        val calls = AnnouncedCalls()
        calls.observe(json("""{"item":{"type":"function_call","call_id":"b","name":"two"}}"""))
        calls.observe(json("""{"call_id":"a","name":"one","arguments":"{}"}"""))
        calls.observe(json("""{"call_id":"b","arguments":"{}"}"""))
        val listed = json("""{"type":"function_call","call_id":"a","name":"one","arguments":"{}","status":"completed"}""")
        val all = calls.complete(listOf(json("""{"type":"message"}"""), listed))
        assertEquals(listOf("one", "two"), all.map { it.getValue("name").jsonPrimitive.content })
        assertEquals(emptyList<JsonObject>(), calls.complete(emptyList()))
    }

    @Test fun `only a wrong or used up key asks for another`() {
        fun of(kind: LiveVoiceException.Kind, code: Long? = null) = liveKeyRejection(VoiceModelError.from(LiveVoiceException(kind, code)))
        assertEquals(KeyRejection(401, null), of(LiveVoiceException.Kind.AUTH, 1008))
        assertEquals(KeyRejection(403, null, record = false), of(LiveVoiceException.Kind.AUTH, 403))
        assertEquals(KeyRejection(429, null), of(LiveVoiceException.Kind.RATE_LIMITED))
        assertNull(of(LiveVoiceException.Kind.NETWORK))
        assertNull(of(LiveVoiceException.Kind.PROVIDER))
    }
}
