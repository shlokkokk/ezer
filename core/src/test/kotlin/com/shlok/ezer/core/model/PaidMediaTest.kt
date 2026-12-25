package com.shlok.ezer.core.model

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit

/** Pictures and videos that are already made and paid for. */
class PaidMediaTest {
    private lateinit var server: MockWebServer
    private val seen = ConcurrentLinkedQueue<String>()
    private val base get() = server.url("/v1").toString().trimEnd('/')
    private val clip = VideoRequest("a cat", 4, "16:9", "720p")

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    private fun serve(answer: (RecordedRequest) -> MockResponse) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += "${request.method} ${request.requestUrl!!.encodedPath}"
                return answer(request)
            }
        }
    }

    private fun sora(timeoutMs: Long = 20_000) = OpenAiVideosModel(base, "k", "sora-2", OpenAiVideos.capabilities("sora-2"), OkHttpClient(), pollMs = 1, timeoutMs = timeoutMs)

    private val silent get() = MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
    private val slow get() = MockResponse().setBody("x".repeat(100_000)).throttleBody(1_000, 2, TimeUnit.SECONDS)

    private suspend fun stopsAtOnce(what: String, loading: String, work: suspend () -> Unit) = kotlinx.coroutines.coroutineScope {
        seen.clear()
        val job = launch(Dispatchers.Default) { work() }
        withTimeout(5_000) { while (loading !in seen) delay(10) }
        delay(200)
        val start = System.nanoTime()
        job.cancel()
        job.join()
        val took = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        assertTrue("$what stopped after $took ms", took < 1_000)
        assertEquals(what, 1, seen.count { it.startsWith("POST") })
    }

    @Test(timeout = 60_000) fun stopEndsTheLoadingOfAPictureAtOnce() = runBlocking {
        for ((how, file) in listOf("before the answer" to { silent }, "in the body" to { slow })) {
            serve { if (it.method == "POST") MockResponse().setBody("""{"data":[{"url":"${server.url("/file.png")}"}]}""") else file() }
            stopsAtOnce("picture $how", "GET /file.png") { OpenAiImagesModel(base, "k", "m", ImageCapabilities(false), OkHttpClient()).generate(ImageRequest("cat")) }
        }
    }

    @Test(timeout = 60_000) fun stopEndsTheLoadingOfAVideoAtOnce() = runBlocking {
        for ((how, file) in listOf("before the answer" to { silent }, "in the body" to { slow })) {
            serve {
                when {
                    it.method == "POST" -> MockResponse().setBody("""{"id":"v1","status":"queued"}""")
                    it.path!!.endsWith("/content") -> file()
                    else -> MockResponse().setBody("""{"id":"v1","status":"completed"}""")
                }
            }
            stopsAtOnce("video $how", "GET /v1/videos/v1/content") { sora().generate(clip) }
        }
    }

    /** The job is taken. Its state is answered with [states], the last one again and again. */
    private fun job(vararg states: MockResponse) {
        val left = ConcurrentLinkedQueue(states.toList())
        serve {
            when {
                it.method == "POST" -> MockResponse().setBody("""{"id":"v1","status":"queued"}""")
                it.method == "DELETE" -> MockResponse()
                it.path!!.endsWith("/content") -> MockResponse().setBody("mp4")
                else -> (if (left.size > 1) left.poll() else left.peek()).clone()
            }
        }
    }

    private fun status(code: Int) = MockResponse().setResponseCode(code).setBody("""{"error":{"message":"x"}}""")
    private val completed = MockResponse().setBody("""{"id":"v1","status":"completed"}""")
    private val deletions get() = seen.count { it.startsWith("DELETE") }

    @Test(timeout = 60_000) fun aLongOutageDoesNotThrowThePaidVideoAway() = runBlocking {
        job(*Array(7) { status(503) }, status(404), status(401), MockResponse().setBody("<html>gateway</html>"), completed)
        assertEquals("mp4", sora().generate(clip).bytes?.decodeToString())
        assertEquals(0, deletions)
    }

    @Test(timeout = 60_000) fun aJobThatIsNeverAnsweredEndsAtTheTimeLimitAndIsNotDeleted() = runBlocking {
        job(status(503))
        assertTrue(runCatching { sora(timeoutMs = 300).generate(clip) }.exceptionOrNull() is VideoModelError.Timeout)
        assertEquals(0, deletions)
    }

    @Test(timeout = 60_000) fun aClearAnswerEndsTheAskingWithoutDeleting() = runBlocking {
        for ((code, expected) in listOf(404 to ModelError.ModelNotFound::class, 401 to ModelError.Auth::class)) {
            job(status(code))
            assertEquals(expected, runCatching { sora().generate(clip) }.exceptionOrNull()!!::class)
            assertEquals(0, deletions)
        }
    }

    @Test(timeout = 60_000) fun theUsersStopStillDeletesTheJob() = runBlocking {
        job(MockResponse().setBody("""{"id":"v1","status":"in_progress"}"""))
        val work = launch(Dispatchers.Default) { sora().generate(clip) }
        withTimeout(5_000) { while ("GET /v1/videos/v1" !in seen) delay(10) }
        work.cancel()
        work.join()
        assertEquals(1, deletions)
    }

    @Test(timeout = 60_000) fun theLinkOfAFinishedVideoIsAskedForAgain() = runBlocking {
        val links = ConcurrentLinkedQueue(listOf(status(503), status(502)))
        serve {
            when {
                it.method == "POST" -> MockResponse().setBody("""{"task_id":"m1","base_resp":{"status_code":0}}""")
                "/files/retrieve" in it.path!! -> links.poll() ?: MockResponse().setBody("""{"file":{"download_url":"https://v/2.mp4"}}""")
                else -> MockResponse().setBody("""{"status":"Success","file_id":"42"}""")
            }
        }
        val model = MiniMaxHailuo.create(VideoEndpoint(base, "k", "MiniMax-Hailuo-2.3", OkHttpClient()))
        AsyncVideoModel::class.java.getDeclaredField("pollMs").apply { isAccessible = true }.setLong(model, 1)
        assertEquals("https://v/2.mp4", model.generate(VideoRequest("a cat", 6, "16:9", "768p")).url)
    }
}
