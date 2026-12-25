package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ImageAspect
import com.shlok.ezer.core.model.ImageCapabilities
import com.shlok.ezer.core.model.ImageDialect
import com.shlok.ezer.core.model.ImageError
import com.shlok.ezer.core.model.ImageModel
import com.shlok.ezer.core.model.ImageReference
import com.shlok.ezer.core.model.ImageRequest
import com.shlok.ezer.core.model.ModelError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class PicturesTest {
    private val wish = ImageRequest("a hill")
    private val marks = Marks()

    private fun every(http: OkHttpClient, base: String = "https://pictures.example/v1"): Map<String, ImageModel> = buildMap {
        put("OpenAI", OpenAiImagesModel(base, "first", "m", drawAll, http, keySupplier = twoKeys(), keyLedger = marks))
        put("Gemini", GeminiImageModel(base, "first", "m", drawAll, http, keySupplier = twoKeys(), keyLedger = marks))
        for (one in ImageDialect.entries) put(one.name, VendorImageModel(one, base, "first", "m", drawAll, http, keySupplier = twoKeys(), keyLedger = marks))
    }

    @Test fun `one picture that is lost does not take the others along`() = runBlocking {
        val two = """{"data":[{"url":"https://cdn.example/gone"},{"url":"https://cdn.example/a"}]}"""
        val wire = Wire { asked, _ -> when (asked.path) { "/gone" -> says("", 404); "/a" -> Said(200, png(), "image/png"); else -> says(two) } }
        assertEquals(1, every(wire.http).getValue("Seedream").generate(wish.copy(count = 2)).images.size)
    }

    private fun link(name: String, to: String) = when (name) {
        "DashScope" -> """{"output":{"choices":[{"message":{"content":[{"image":"$to"}]}}]}}"""
        "MiniMax" -> """{"data":{"image_urls":["$to"]},"base_resp":{"status_code":0}}"""
        else -> """{"data":[{"url":"$to"}]}"""
    }

    private fun data(name: String) = when (name) {
        "Gemini" -> """{"candidates":[{"content":{"parts":[{"text":"T"},{"inlineData":{"mimeType":"image/png","data":"$png64"}}]}}]}"""
        "MiniMax" -> """{"data":{"image_base64":["$png64"]}}"""
        "DashScope" -> link(name, "data:image/png;base64,$png64")
        else -> """{"data":[{"b64_json":"$png64","revised_prompt":"R"}]}"""
    }

    @Test fun `every service gives its picture`() = runBlocking {
        for (name in every(testHttp).keys) {
            val wire = Wire { _, _ -> says(data(name)) }
            val made = every(wire.http).getValue(name).generate(wish).images.single()
            assertEquals(name, listOf("image/png", 4, 3), listOf(made.mime, made.width, made.height))
            assertEquals(name, 1, wire.asked.size)
            assertFalse(name, "first" in wire.asked[0].url.toString())
        }
        assertEquals(List(8) { "+first" }, marks.all)
    }

    @Test fun `8_2 when it is not clear whether the order arrived nobody gets it again`() = runTest {
        val unclear = mapOf<String, () -> Said>("line" to { broken() }, "500" to { says("{}", 500) }, "408" to { says("", 408) }, "junk" to { says("<html>") }, "none" to { says("{}") })
        for (name in every(testHttp).keys) for ((about, answer) in unclear) {
            marks.all.clear()
            val wire = Wire { _, _ -> answer() }
            val error = runCatching { every(wire.http).getValue(name).generate(wish) }.exceptionOrNull()
            assertTrue("$name $about $error", error is ModelError)
            assertEquals("$name $about", 1, wire.asked.size)
            assertFalse("$name $about ${marks.all}", marks.all.any { it.startsWith("-") })
            assertFalse("$name $about", surelyNotMade(error!!))
        }
    }

    @Test fun `7_47 the order goes out once on a real line too`() {
        val dropped = listOf(
            MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST), MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY).setBody("x".repeat(100)),
            MockResponse().setResponseCode(408), MockResponse().setResponseCode(503).setHeader("Retry-After", "0"),
        )
        for (answer in dropped) MockWebServer().use { server ->
            // An old connection that the server has closed meanwhile.
            server.enqueue(json(data("OpenAI")))
            server.enqueue(answer)
            repeat(3) { server.enqueue(json(data("OpenAI"))) }
            val model = OpenAiImagesModel(server.url("/v1").toString(), "k", "m", drawAll, testHttp)
            runBlocking { model.generate(wish) }
            assertTrue("$answer", failure { runBlocking { model.generate(wish) } } is ModelError)
            assertEquals("$answer", 2, server.requestCount)
        }
    }

    @Test fun `another key only after a refusal`() = runBlocking {
        for (name in every(testHttp).keys) {
            marks.all.clear()
            val wire = Wire { _, n -> if (n == 0) says("""{"error":{"message":"no"}}""", 429) else says(data(name)) }
            every(wire.http).getValue(name).generate(wish)
            assertEquals(name, listOf("-first 429", "+second"), marks.all)
        }
    }

    @Test fun `7_48 a finished picture that cannot be loaded is not ordered again`() = runTest {
        for (name in every(testHttp).keys - "Gemini") for (status in listOf(403, 404, 500)) {
            marks.all.clear()
            val wire = Wire { asked, _ -> if ("cdn" in asked.url.host) says("", status) else says(link(name, "https://cdn.example/x.png")) }
            val error = runCatching { every(wire.http).getValue(name).generate(wish) }.exceptionOrNull()
            assertTrue("$name $error", error is ImageError.NotFetched && error.reason.let { it is ModelError.Server && it.status == status })
            assertEquals(name, 1, wire.count("pictures.example"))
            assertEquals(name, if (status == 500) 3 else 1, wire.count("cdn.example"))
            assertEquals(name, listOf("+first"), marks.all)
        }
    }

    @Test fun `7_49 8_3 the key does not go where the picture lies`() = runBlocking {
        MockWebServer().use { other ->
            other.enqueue(MockResponse().setBody(okio.Buffer().write(png())))
            MockWebServer().use { server ->
                server.enqueue(json(link("OpenAI", server.url("/x.png").toString())))
                server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other.url("/y.png")))
                OpenAiImagesModel(server.url("/v1").toString(), "secret-key", "m", drawAll, testHttp, mapOf("x-api-key" to "own-key-123")).generate(wish)
                assertEquals("Bearer secret-key", server.takeRequest().getHeader("Authorization"))
                val seen = listOf(server.takeRequest(), other.takeRequest())
                assertTrue(seen.toString(), seen.none { it.getHeader("Authorization") != null || it.getHeader("x-api-key") != null })
            }
        }
    }

    @Test fun `what the model cannot do is never sent`() = runBlocking {
        val can = ImageCapabilities(false, 0, 2, setOf(ImageAspect.Square))
        val wire = Wire { _, _ -> says(data("OpenAI")) }
        val model = OpenAiImagesModel("https://a.example/v1", "k", "m", can, wire.http)
        val picture = ImageReference(png(), "image/png")
        for (wrong in listOf(ImageRequest(" "), ImageRequest("x", ImageAspect.Wide), ImageRequest("x", count = 0), ImageRequest("x", count = 3), ImageRequest("x", references = listOf(picture))))
            assertTrue(runCatching { model.generate(wrong) }.exceptionOrNull() is ImageError.Unsupported)
        assertEquals(0, wire.asked.size)
    }

    @Test fun `errors in a good answer keep their meaning`() = runBlocking {
        val said = mapOf(
            "DashScope" to listOf("""{"code":"Throttling.RateQuota","message":"slow"}""" to ModelError.RateLimited::class, """{"code":"InvalidApiKey","message":"x"}""" to ModelError.Auth::class,
                """{"code":"DataInspectionFailed","message":"x"}""" to ModelError.ContentRefused::class, """{"code":"Arrearage","message":"x"}""" to ModelError.QuotaExceeded::class),
            "MiniMax" to listOf("""{"base_resp":{"status_code":1008,"status_msg":"x"}}""" to ModelError.QuotaExceeded::class, """{"base_resp":{"status_code":1026,"status_msg":"x"}}""" to ModelError.ContentRefused::class,
                """{"base_resp":{"status_code":1004,"status_msg":"x"}}""" to ModelError.Auth::class),
            "OpenAI" to listOf("""{"error":{"code":429,"message":"x"}}""" to ModelError.RateLimited::class, """{"error":{"code":"content_policy_violation"}}""" to ModelError.ContentRefused::class),
            "Gemini" to listOf("""{"promptFeedback":{"blockReason":"SAFETY"}}""" to ModelError.ContentRefused::class, """{"candidates":[{"finishReason":"IMAGE_SAFETY"}]}""" to ModelError.ContentRefused::class),
        )
        for ((name, cases) in said) for ((body, wanted) in cases) {
            val error = runCatching { every(Wire { _, _ -> says(body) }.http).getValue(name).generate(wish) }.exceptionOrNull()
            assertEquals("$name $body", wanted, error!!::class)
        }
    }

    @Test fun `data that is no picture`() = runBlocking {
        fun error(entry: String) = failure { runBlocking { every(Wire { _, _ -> says("""{"data":[$entry]}""") }.http).getValue("OpenAI").generate(wish) } }
        assertTrue(error("""{"b64_json":"!!!!="}""") is ImageError.BadImage)
        assertTrue(error("""{"b64_json":"aGVsbG8gd29ybGQsIGhlbGxv"}""") is ImageError.BadImage)
        assertTrue(error("""{"url":"file:///etc/passwd"}""") is ImageError.BadImage)
        val large = every(Wire { asked, _ -> if ("cdn" in asked.url.host) Said(200, ByteArray(21 * 1024 * 1024), "image/png") else says(link("OpenAI", "https://cdn.example/x")) }.http)
        assertTrue(runCatching { large.getValue("OpenAI").generate(wish) }.exceptionOrNull() is ImageError.TooLarge)
    }

    @Test fun `9_1_C stop ends the loading of a picture at once`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(json(link("OpenAI", server.url("/x.png").toString())))
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val job = async(Dispatchers.IO) { OpenAiImagesModel(server.url("/v1").toString(), "k", "m", drawAll, testHttp).generate(wish) }
            repeat(2) { server.takeRequest(5, TimeUnit.SECONDS) }
            val begin = System.nanoTime()
            job.cancelAndJoin()
            assertTrue((System.nanoTime() - begin) / 1_000_000 < 500)
        }
    }

    @Test fun `a backup that may cost a second time is asked about first`() = runTest {
        var asked = 0
        fun pair(first: Said?, answer: Boolean?): Pair<ImageModel, Wire> {
            val wire = Wire { one, _ -> if ("one" in one.url.host) first ?: broken() else says(data("OpenAI")) }
            fun model(host: String) = OpenAiImagesModel("https://$host.example/v1", "k", host, drawAll, wire.http)
            return ImageModelWithBackups(listOf(model("one"), model("two")), null, answer?.let { { charge -> asked++; assertEquals("one" to "two", charge.failed to charge.next); it } }) to wire
        }
        for (unclear in listOf(null, says("", 500), says("{}"), says(link("OpenAI", "https://one.example/x.png")))) {
            asked = 0
            pair(unclear, true).let { (model, wire) -> model.generate(wish); assertEquals(1, asked); assertEquals("two", model.name); assertEquals(1, wire.count("two.example")) }
            pair(unclear, false).let { (model, wire) -> assertTrue(runCatching { model.generate(wish) }.isFailure); assertEquals(0, wire.count("two.example")) }
            pair(unclear, null).let { (model, wire) -> assertTrue(runCatching { model.generate(wish) }.isFailure); assertEquals(0, wire.count("two.example")) }
        }
        asked = 0
        for (refusal in listOf(401, 402, 404, 429, 503)) pair(says("{}", refusal), null).let { (model, _) -> model.generate(wish) }
        assertEquals("a clear no costs nothing", 0, asked)
    }

    @Test fun `a backup gets only what it can draw`() = runBlocking {
        val small = ImageCapabilities(false, 0, 1, setOf(ImageAspect.Square))
        val wire = Wire { one, _ -> if ("one" in one.url.host) says("", 401) else says(data("OpenAI")) }
        val first = OpenAiImagesModel("https://one.example/v1", "k", "one", drawAll, wire.http)
        val model = ImageModelWithBackups(listOf(first, OpenAiImagesModel("https://two.example/v1", "k", "two", small, wire.http)))
        model.generate(ImageRequest("x", count = 3))
        assertEquals("1", wire.asked.last().json["n"].toString())
        assertTrue(runCatching { model.generate(ImageRequest("x", ImageAspect.Wide)) }.exceptionOrNull() is ModelError.Auth)
        assertEquals(1, wire.count("two.example"))
        assertSame(first.capabilities, model.capabilities)
        assertNull(runCatching { model.generate(wish) }.exceptionOrNull())
    }
}
