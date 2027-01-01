package com.shlok.ezer.voice.model

import com.shlok.ezer.core.engine.model.KeyPool
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.voice.CallRealtimeSession
import com.shlok.ezer.voice.LiveVoiceEvent
import com.shlok.ezer.voice.LiveVoiceException
import com.shlok.ezer.voice.LiveVoiceException.Kind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PooledRealtimeTest {
    private val pool = KeyPool().apply { register(ACCOUNT, listOf("k1", "k2", "k3")) }
    private val providers = object : VoiceProviderAccountSource {
        override fun provider(id: String) = Provider(id, "Gemini", ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com")
        override fun activeApiKey(id: String) = pool.getActiveKey(id) ?: "k1"
        override fun hasKey(id: String) = true
        override fun keyRevision(id: String) = 0L
        override fun headers(provider: Provider) = emptyMap<String, String>()
        override fun keyCount(id: String) = pool.keyCount(id)
        override fun hasFreeKey(id: String) = listOf("k1", "k2", "k3").any { pool.statusOf(id, it) == KeyPool.KeyStatus.Active }
        override fun keyLedger(id: String) = pool.ledger(id)
    }
    private val owned = object : VoiceOwnedAccountSource {
        override fun read(secretId: String): VoiceCredentials? = null
        override fun credentialsConfigured(secretId: String) = false
        override fun configurationToken(secretId: String) = ""
    }
    private val resolver = VoiceAccountResolver(providers, owned)
    private val service = VoiceService("s", "Gemini", VoiceAccount.ExistingProvider(ACCOUNT))
    private val model = resolver.resolve(service, VoiceModel("s", "m", "M", realtime = RealtimeBinding(RealtimeProtocol.GeminiLive)))

    private class Session(vararg said: LiveVoiceEvent) : CallRealtimeSession {
        override val events: Flow<LiveVoiceEvent> = flowOf(*said)
        override fun sendPcm16(bytes: ByteArray, byteCount: Int) = true
        override fun sendGreeting(text: String) = true
        override fun setMuted(muted: Boolean) = true
        override fun close() = Unit
    }

    @Test fun `a refused key hands over to the next one`() = runTest {
        val tried = mutableListOf<String>()
        resolver.openPooled(model) {
            tried += it.account.credentials.apiKey
            when (tried.size) {
                1 -> throw LiveVoiceException(Kind.AUTH, 1008)
                2 -> throw VoiceModelError.from(LiveVoiceException(Kind.RATE_LIMITED))
                else -> Session()
            }
        }
        assertEquals(setOf("k1", "k2", "k3"), tried.toSet())
        assertEquals(
            listOf(KeyPool.KeyStatus.Exhausted, KeyPool.KeyStatus.RateLimited, KeyPool.KeyStatus.Active), tried.map { pool.statusOf(ACCOUNT, it) },
        )
    }

    @Test fun `a service that is down or a model that is gone costs no keys`() = runTest {
        for (kind in listOf(Kind.NETWORK, Kind.PROVIDER, Kind.TIMEOUT)) {
            var tries = 0
            try { resolver.openPooled(model) { tries++; throw LiveVoiceException(kind) }; fail("opened") } catch (e: LiveVoiceException) { assertEquals(kind, e.kind) }
            assertEquals(1, tries)
        }
        assertTrue(resolver.hasFreeKey(service))
    }

    @Test fun `a limit reached in the middle of a call rests that key`() = runTest {
        repeat(3) {
            assertTrue(resolver.hasFreeKey(service))
            resolver.openPooled(model) { Session(LiveVoiceEvent.Failed(LiveVoiceException(Kind.RATE_LIMITED))) }.events.toList()
        }
        assertFalse(resolver.hasFreeKey(service))
    }

    private companion object { const val ACCOUNT = "p1" }
}
