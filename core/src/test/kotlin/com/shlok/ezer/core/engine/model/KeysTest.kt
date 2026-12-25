package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.KeyLedger
import com.shlok.ezer.core.model.ModelError
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeysTest {
    private var now = 0L
    private val pool = KeyPool({ now }).apply { register("p", "key-aaaaaa,key-bbbbbb,key-cccccc") }
    private val statuses get() = listOf("key-aaaaaa", "key-bbbbbb", "key-cccccc").map { pool.statusOf("p", it).toString()[0] }.joinToString("")
    private val options get() = Options(more = { pool.getActiveKey("p") }, ledger = pool.ledger("p"))
    private fun Fake.keys() = List(server.requestCount) { request().headers.joinToString { it.second }.let { all -> Regex("key-(\\w)\\w*").find(all)?.groupValues?.get(1) } }.joinToString("")

    @Test fun `7_38 a model that no key may use is tried with every key and marks none`() = with(Service.Chat, options) {
        repeat(3) { answers(json("""{"error":{"message":"You are not authorized to access this model"}}""", 403)) }
        assertTrue(fails() is ModelError.ModelNotAvailable)
        assertEquals("abc" to "AAA", keys() to statuses)
    }

    @Test fun `7_39 8_8 a bad request or a broken server never costs a key`() = everyService({ pool.reset(); options }) {
        for (status in listOf(400, 404, 408, 422, 500, 503)) { answers(json("{}", status)); fails() }
        assertEquals(6, server.requestCount)
        assertEquals("AAA", statuses)
        answers(json("""{"error":{"message":"API key not valid"}}""", 400), json(service.whole("x")))
        ask(stream = false)
        assertEquals(1, statuses.count { it == 'E' })
    }

    @Test fun `wrong keys stay out, busy ones come back after their time`() = with(Service.Chat, options) {
        answers(json("{}", 401), json("{}", 429).setHeader("Retry-After", "30"), json(service.whole("x")))
        ask(stream = false)
        assertEquals("ERA", statuses)
        assertEquals(mapOf("p" to setOf("key-aaaaaa")), pool.rejected.value)
        now = 29_999
        assertEquals(listOf("key-cccccc", "key-cccccc"), List(2) { pool.getActiveKey("p") })
        now = 30_000
        assertEquals("key-bbbbbb", pool.getActiveKey("p"))
    }

    @Test fun `8_9 when every key is refused the last answer is the error, each key asked once`() = everyService({ pool.reset(); options }) {
        repeat(3) { answers(json("{}", 401)) }
        assertTrue(fails() is ModelError.Auth)
        assertEquals(3, server.requestCount)
        // Now the key the model was made with shows the user the real answer.
        answers(json("{}", 401))
        assertTrue(fails() is ModelError.Auth)
        assertEquals(4, server.requestCount)
    }

    @Test fun `7_40 a key changes before the first event and never after it`() = everyService({ pool.reset(); options }) {
        answers(events(service.failure("""{"code":429}""")), events(service.said("ok")))
        assertEquals("ok", ask().text)
        answers(events(service.half("half") + service.failure("""{"code":429}""")))
        val before = server.requestCount
        assertTrue(fails() is ModelError.RateLimited)
        assertEquals(before + 1, server.requestCount)
    }

    @Test fun `7_41 the same keys saved again change nothing, a new list keeps known states`() {
        pool.markRateLimited("p", "key-aaaaaa", 50_000)
        pool.markExhausted("p", "key-bbbbbb")
        pool.register("p", "key-aaaaaa,key-bbbbbb,key-cccccc")
        assertEquals("REA", statuses)
        pool.register("p", listOf("key-bbbbbb", "key-dddddd", "key-aaaaaa"))
        assertEquals("RE", statuses.take(2))
        pool.reactivate("p")
        assertEquals("RA", statuses.take(2))
        assertTrue(pool.rejected.value.isEmpty())
        pool.register("p", emptyList())
        assertEquals(0, pool.keyCount("p"))
        assertNull(pool.getActiveKey("p"))
    }

    @Test fun `7_42 a key that works after a false alarm is free again`() {
        pool.markRejected("p", "key-aaaaaa", 403)
        pool.recordSuccess("p", "key-aaaaaa")
        assertEquals("AAA", statuses)
        assertTrue(pool.rejected.value.isEmpty())
    }

    @Test fun `a shorter wait does not end a longer one, and nobody waits less than two seconds`() {
        pool.markRateLimited("p", "key-aaaaaa", 60_000)
        pool.markRateLimited("p", "key-aaaaaa", 0)
        pool.markRateLimited("p", "key-bbbbbb", 0)
        now = 1_999
        assertEquals("key-cccccc", pool.getActiveKey("p"))
        now = 2_000
        assertEquals(setOf("key-bbbbbb", "key-cccccc"), List(4) { pool.getActiveKey("p") }.toSet())
    }

    @Test fun `7_43 a wrapped error is found eight deep`() {
        fun wrapped(times: Int) = (1..times).fold<Int, Throwable>(ModelError.QuotaExceeded()) { e, _ -> RuntimeException(e) }
        assertEquals(429, keyRejectionOf(wrapped(7))?.status)
        assertNull(keyRejectionOf(wrapped(8)))
    }

    @Test fun `twenty requests at once share the keys and none is lost`() = with(Service.Chat, options) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = if ("key-c" in request.getHeader("Authorization")!!) json(service.whole("ok")) else json("{}", 401)
        }
        runBlocking { List(20) { async { model.complete("", hello, emptyList()) } }.awaitAll() }.forEach { assertEquals("ok", it.text) }
        assertEquals("EEA", statuses)
    }

    @Test fun `without a ledger or a key there is one attempt`() = runBlocking {
        for ((key, ledger) in listOf<Pair<String?, KeyLedger?>>("a" to null, null to pool.ledger("p"))) {
            var sent = 0
            val error = runCatching { withKeyRotationOnFailure({ key }, ledger) { sent++; throw ModelError.Auth() } }.exceptionOrNull()
            assertTrue(error is ModelError.Auth)
            assertEquals(1, sent)
        }
    }

    @Test fun `a success is reported once, also for results that are no exception`() = runBlocking {
        val left = ArrayDeque(listOf("a", "a", "b"))
        val log = ArrayList<String>()
        val ledger = object : KeyLedger {
            override fun rejected(key: String, retryAfterMs: Long?, status: Int) { log += "$key $status" }
            override fun accepted(key: String) { log += "$key ok" }
        }
        val status = withKeyRotation({ left.removeFirstOrNull() }, ledger, { s: Int -> if (s == 401) com.shlok.ezer.core.model.KeyRejection(401, null) else null }, { it == 200 }) { if (it == "a") 401 else 200 }
        assertEquals(200, status)
        assertEquals(listOf("a 401", "b ok"), log)
    }

    @Test fun `7_33 typed keys are cleaned and split`() {
        assertEquals(listOf("a", "b", "c"), KeyText.list(" [\"a\", 'b';\n`c`,\u200Ba, bad\u4e2d]"))
        assertEquals(emptyList<String>(), KeyText.list(null))
        assertEquals(KeyText.Accepted("ab ", KeyText.Notice.InvisibleRemoved), KeyText.accept("a\u200Bb "))
        assertEquals(KeyText.Notice.IllegalCharacters, KeyText.accept("a\nb").notice)
        assertEquals(KeyText.Notice.None, KeyText.accept("ab").notice)
    }

    @Test fun `the late success of an older request does not end the rest of a busy key`() {
        pool.markRateLimited("p", "key-aaaaaa", 30_000)
        pool.recordSuccess("p", "key-aaaaaa")
        assertEquals("RAA", statuses)
        now = 30_000
        pool.recordSuccess("p", "key-aaaaaa")
        assertEquals("AAA", statuses)
    }
}
