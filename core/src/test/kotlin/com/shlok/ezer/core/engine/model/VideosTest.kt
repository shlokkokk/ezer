package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.VideoCapabilities
import com.shlok.ezer.core.model.VideoEndpoint
import com.shlok.ezer.core.model.VideoJobStage
import com.shlok.ezer.core.model.VideoModelError
import com.shlok.ezer.core.model.VideoRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One service: what it says when a job is taken, runs, is ready or has failed. */
internal enum class Films(val id: String, val make: (HttpUrl, String) -> VideoService, val taken: String, val runs: String, val ready: String, val failed: String, val busy: String?) {
    OpenAi("openai-videos", ::OpenAiVideo, """{"id":"j","status":"queued"}""", """{"id":"j","status":"in_progress"}""", """{"id":"j","status":"completed"}""", """{"id":"j","status":"failed","error":{"code":"x","message":"WHY"}}""", null),
    Wan("dashscope-wan", ::WanVideo, """{"output":{"task_id":"j","task_status":"PENDING"}}""", """{"output":{"task_id":"j","task_status":"RUNNING"}}""", """{"output":{"task_status":"SUCCEEDED","video_url":"$LINK"}}""",
        """{"output":{"task_status":"FAILED","code":"C","message":"WHY"}}""", """{"code":"Throttling","message":"x"}"""),
    Hailuo("minimax-hailuo", ::HailuoVideo, """{"task_id":"j","base_resp":{"status_code":0}}""", """{"status":"Processing"}""", """{"status":"Success","file_id":"f"}""", """{"status":"Fail","base_resp":{"status_code":0,"status_msg":"WHY"}}""",
        """{"base_resp":{"status_code":1002,"status_msg":"x"}}"""),
    Cog("zhipu-cogvideo", ::CogVideo, """{"id":"j","task_status":"PROCESSING"}""", """{"task_status":"PROCESSING"}""", """{"task_status":"SUCCESS","video_result":[{"url":"$LINK"}]}""", """{"task_status":"FAIL","message":"WHY"}""", null),
    Silicon("siliconflow-video", ::SiliconFlowVideo, """{"requestId":"j"}""", """{"status":"InProgress"}""", """{"status":"Succeed","results":{"videos":[{"url":"$LINK"}]}}""", """{"status":"Failed","reason":"WHY"}""", null),
    Kling("kling", ::KlingVideo, """{"code":0,"data":{"id":"j"}}""", """{"code":0,"data":[{"id":"j","status":"processing"}]}""", """{"code":0,"data":[{"id":"j","status":"succeeded","outputs":[{"url":"$LINK"}]}]}""",
        """{"code":0,"data":[{"id":"j","status":"failed","message":"WHY"}]}""", """{"code":1302,"message":"x"}""");

    fun orders(asked: Asked) = asked.method == "POST" && !asked.path.endsWith("/status") && !asked.path.endsWith("/cancel")
}

private const val LINK = "https://cdn.example/v.mp4"

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class VideosTest {
    private val can = VideoCapabilities(1..12, setOf("16:9"), setOf("720p"))
    private val wish = VideoRequest("a hill", 4, "16:9", "720p")
    private val marks = Marks()

    private fun TestScope.model(films: Films, wire: Wire) = VideoJobModel(
        VideoEndpoint("https://films.example", "first", "m", wire.http, nextKey = twoKeys(), keyLedger = marks), can, films.make("https://films.example/v1".toHttpUrl(), "m"), 5_000,
        outside = Outside(elapsedMs = { testScheduler.currentTime }),
    )

    /** [state] says what each question gets. Everything else goes well. */
    private fun wire(films: Films, order: () -> Said = { says(films.taken) }, state: (Int) -> Said = { says(films.ready) }): Wire {
        var questions = 0
        return Wire { asked, _ ->
            when {
                films.orders(asked) -> order()
                asked.method == "DELETE" || asked.path.endsWith("/cancel") -> says("{}")
                "retrieve" in asked.path -> says("""{"file":{"download_url":"$LINK"}}""")
                asked.path.endsWith("/content") -> Said(200, byteArrayOf(1, 2, 3), "video/mp4")
                else -> state(questions++)
            }
        }
    }

    private fun Wire.orders(films: Films) = asked.count(films::orders)

    @Test fun `every service orders once and gives the video`() = runTest {
        for (films in Films.entries) {
            val wire = wire(films) { n -> says(if (n < 2) films.runs else films.ready) }
            val stages = ArrayList<VideoJobStage>()
            val video = model(films, wire).generate(wish) { stages += it }
            assertEquals("$films", listOf(VideoJobStage.Submitted, VideoJobStage.Running), stages)
            assertEquals("$films", "j", video.jobId)
            assertEquals("$films", 4_000L, video.durationMs)
            if (films == Films.OpenAi) assertArrayEquals(byteArrayOf(1, 2, 3), video.bytes) else assertEquals("$films", LINK, video.url)
            assertEquals("$films", 1, wire.orders(films))
            assertTrue("$films", wire.asked.all { it.headers["Authorization"] == "Bearer first" && it.url.host == "films.example" })
        }
    }

    @Test fun `7_46 8_2 an order that is not clear is never sent again`() = runTest {
        val unclear = mapOf<String, () -> Said>("line" to { broken() }, "500" to { says("{}", 500) }, "502" to { says("<html>", 502) }, "junk" to { says("<html>") }, "no name" to { says("{}") }, "408" to { says("", 408) })
        for (films in Films.entries) for ((about, order) in unclear) {
            marks.all.clear()
            val wire = wire(films, order)
            val error = runCatching { model(films, wire).generate(wish) }.exceptionOrNull()
            assertTrue("$films $about $error", error is VideoModelError.Unconfirmed)
            assertEquals("$films $about", 1, wire.asked.size)
            assertEquals("$films $about", emptyList<String>(), marks.all)
        }
    }

    @Test fun `a clear no takes the next key and is no order`() = runTest {
        for (films in Films.entries) for (status in listOf(401, 429)) {
            var first = true
            val wire = wire(films, { if (first) says("{}", status).also { first = false } else says(films.taken) })
            model(films, wire).generate(wish)
            assertEquals("$films", listOf("Bearer first", "Bearer second"), wire.asked.filter(films::orders).map { it.headers["Authorization"] })
            // The job belongs to the key that ordered it.
            assertTrue("$films", wire.asked.filterNot(films::orders).all { it.headers["Authorization"] == "Bearer second" })
        }
        for (status in listOf(400, 402, 503)) {
            val error = runCatching { model(Films.Cog, wire(Films.Cog, { says("{}", status) })).generate(wish) }.exceptionOrNull()
            assertTrue("$status $error", error is ModelError)
        }
        val never = wire(Films.Cog, { broken(sent = false) })
        assertTrue(runCatching { model(Films.Cog, never).generate(wish) }.exceptionOrNull() is ModelError.Network)
    }

    @Test fun `a no in a good answer is a no`() = runTest {
        for ((films, body, wanted) in listOf(
            Triple(Films.Wan, """{"code":"InvalidParameter","message":"size"}""", ModelError.Server::class), Triple(Films.Hailuo, """{"task_id":"","base_resp":{"status_code":1008,"status_msg":"x"}}""", ModelError.QuotaExceeded::class),
            Triple(Films.Hailuo, """{"base_resp":{"status_code":1026}}""", ModelError.ContentRefused::class), Triple(Films.Kling, """{"code":1301,"message":"x"}""", ModelError.ContentRefused::class),
        )) assertEquals("$films $body", wanted, runCatching { model(films, wire(films, { says(body) })).generate(wish) }.exceptionOrNull()!!::class)
    }

    @Test fun `9_1_F failed questions do not lose the paid video`() = runTest {
        for (films in Films.entries) for (count in listOf(5, 6, 20)) {
            val wire = wire(films) { n -> if (n >= count) says(films.ready) else when (n % 5) { 0 -> says("", 503); 1 -> broken(); 2 -> says("<html>"); 3 -> says("{}", 429); else -> says(films.busy ?: "{}") } }
            assertEquals("$films $count", "j", model(films, wire).generate(wish).jobId)
            assertEquals("$films", 1, wire.orders(films))
            assertEquals("$films", 0, wire.asked.count { it.method == "DELETE" })
        }
    }

    @Test fun `asking ends after 30 minutes and names the job`() = runTest {
        for (films in Films.entries) for (answer in listOf(says(films.runs), says("", 503))) {
            val begin = testScheduler.currentTime
            val wire = wire(films) { answer }
            val error = runCatching { model(films, wire).generate(wish) }.exceptionOrNull()
            assertTrue("$films $error", error is VideoModelError.Timeout && "is j." in error.message!!)
            assertTrue("$films", testScheduler.currentTime - begin in 1_800_000..1_860_000)
            assertEquals("$films", 0, wire.asked.count { it.method == "DELETE" })
        }
    }

    @Test fun `a lasting no to the question ends it`() = runTest {
        for (films in Films.entries) {
            val early = wire(films) { n -> if (n < 5) says("", 404) else says(films.ready) }
            assertEquals("j", model(films, early).generate(wish).jobId)
            val wire = wire(films) { says("", 404) }
            assertTrue(runCatching { model(films, wire).generate(wish) }.exceptionOrNull() is ModelError)
            assertEquals("$films", 7, wire.asked.size)
        }
    }

    @Test fun `a failed job says why`() = runTest {
        for (films in Films.entries) {
            val error = runCatching { model(films, wire(films) { says(films.failed) }).generate(wish) }.exceptionOrNull()
            assertTrue("$films $error", error is VideoModelError.Failed && "WHY" in error.message!!)
        }
        val refused = """{"id":"j","status":"failed","error":{"code":"moderation_blocked","message":"x"}}"""
        assertTrue(runCatching { model(Films.OpenAi, wire(Films.OpenAi) { says(refused) }).generate(wish) }.exceptionOrNull() is ModelError.ContentRefused)
    }

    @Test fun `stop ends the job where the service can do that`() = runTest {
        for (films in Films.entries) {
            val asked = CompletableDeferred<Unit>()
            val wire = wire(films) { asked.complete(Unit); says(films.runs) }
            val job = async { model(films, wire).generate(wish) }
            asked.await()
            job.cancelAndJoin()
            val last = wire.asked.last()
            when (films) {
                Films.OpenAi -> assertEquals("DELETE /v1/videos/j", "${last.method} ${last.path}")
                Films.Wan -> assertEquals("POST /api/v1/tasks/j/cancel", "${last.method} ${last.path}")
                else -> assertFalse("$films", wire.asked.any { it.method == "DELETE" })
            }
            assertEquals("$films", 1, wire.orders(films))
        }
    }

    @Test fun `9_2_20 the link of a finished video is asked for until it comes`() = runTest {
        var tries = 0
        val good = wire(Films.Hailuo)
        val wire = Wire { asked, _ -> if ("retrieve" in asked.path && tries++ < 4) (if (tries % 2 == 0) broken() else says("", 500)) else good.answerTo(asked) }
        assertEquals(LINK, model(Films.Hailuo, wire).generate(wish).url)
        assertEquals(1, wire.orders(Films.Hailuo))
        val never = Wire { asked, _ -> if ("retrieve" in asked.path) says("", 500) else good.answerTo(asked) }
        val error = runCatching { model(Films.Hailuo, never).generate(wish) }.exceptionOrNull()
        assertTrue("$error", error is VideoModelError.BadResponse && "is j." in error.message!!)
    }

    private fun Wire.answerTo(asked: Asked): Said = http.newCall(okhttp3.Request.Builder().url(asked.url).method(asked.method, if (asked.method == "POST") MediaLine.body(asked.json) else null).build()).execute()
        .use { Said(it.code, it.body!!.bytes(), it.body!!.contentType().toString()) }

    @Test fun `an error inside the service leaves open whether the job exists`() = runTest {
        for ((films, answer) in listOf(Films.Wan to """{"code":"InternalError","message":"x"}""", Films.Hailuo to """{"base_resp":{"status_code":1000}}""", Films.Kling to """{"code":5000}""")) {
            val wire = Wire { _, _ -> says(answer) }
            val error = runCatching { model(films, wire).generate(wish) }.exceptionOrNull()
            assertTrue("$films $error", error is VideoModelError.Unconfirmed)
            assertEquals(1, wire.asked.size)
        }
    }

    @Test fun `7_50 what the service cannot do is never ordered`() = runTest {
        for (films in Films.entries) {
            val wire = wire(films)
            // OpenAI takes the nearest length it has.
            for (wrong in listOfNotNull(wish.copy(durationSec = 13).takeIf { films != Films.OpenAi }, wish.copy(aspect = "1:1"), wish.copy(resolution = "4k")))
                assertTrue("$films", runCatching { model(films, wire).generate(wrong) }.exceptionOrNull() is VideoModelError.Unsupported)
            assertEquals("$films", 0, wire.asked.size)
        }
    }

    @Test fun `7_51 only the real hosts are served`() {
        val good = mapOf("openai-videos" to "https://api.openai.com/v1", "dashscope-wan" to "https://dashscope-intl.aliyuncs.com/api/v1", "minimax-hailuo" to "https://api.minimax.io/v1",
            "zhipu-cogvideo" to "https://api.z.ai/api/paas/v4", "siliconflow-video" to "https://api.siliconflow.com/v1", "kling" to "https://api-singapore.klingai.com")
        assertEquals(good.keys, VideoBackends.all.map { it.id }.toSet())
        for ((id, url) in good) {
            assertEquals(id, VideoBackends.forBaseUrl(url)?.id)
            for (wrong in listOf(url.replace("https", "http"), url.replace(".com", ".com.evil.example").replace(".io", ".io.evil.example").replace(".ai", ".ai.evil.example"), url.replace(Regex("https://[^/]*?(?=[a-z]+\\.[a-z]+(/|$))"), "https://evil"), url.replace("https://", "https://a@"),
                url.replaceFirst(Regex("(https://[^/]+)"), "$1:444"))) assertNull(wrong, VideoBackends.forBaseUrl(wrong))
        }
        assertNotNull(VideoBackends.of("kling"))
        assertNull(VideoBackends.of(null))
    }

    @Test fun `a backup never gets a video that may have been taken`() = runTest {
        for (order in listOf<() -> Said>({ broken() }, { says("{}", 500) }, { says("junk") })) {
            val wire = wire(Films.Cog, order)
            val second = wire(Films.Kling)
            assertTrue(runCatching { VideoModelWithBackups(listOf(model(Films.Cog, wire), model(Films.Kling, second))).generate(wish) }.exceptionOrNull() is VideoModelError.Unconfirmed)
            assertEquals(0, second.asked.size)
        }
        val taken = wire(Films.Cog) { says("", 401) }
        val second = wire(Films.Kling)
        assertTrue(runCatching { VideoModelWithBackups(listOf(model(Films.Cog, taken), model(Films.Kling, second))).generate(wish) }.exceptionOrNull() is ModelError.Auth)
        assertEquals(0, second.asked.size)
        val refused = wire(Films.Cog, { says("", 402) })
        assertEquals("j", VideoModelWithBackups(listOf(model(Films.Cog, refused), model(Films.Kling, second))).generate(wish).jobId)
    }

    @Test fun `the nearest wish for a backup`() {
        val can = VideoCapabilities(5..10, setOf("16:9"), setOf("768p", "1080p"), durationsByResolution = mapOf("768p" to setOf(6, 10), "1080p" to setOf(6)))
        assertEquals(wish.copy(durationSec = 6, resolution = "768p"), can.closest(wish))
        assertEquals(wish.copy(durationSec = 10, resolution = "768p"), can.closest(wish.copy(durationSec = 8)))
        assertEquals(wish.copy(durationSec = 6, resolution = "1080p"), can.closest(wish.copy(durationSec = 12, resolution = "1080p")))
        assertNull(can.closest(wish.copy(aspect = "1:1")))
        assertEquals(12, runBlocking { nearest(10, listOf(4, 8, 12)) })
    }
}
