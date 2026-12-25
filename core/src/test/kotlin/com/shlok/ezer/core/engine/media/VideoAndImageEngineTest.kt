package com.shlok.ezer.core.engine.media

import com.shlok.ezer.core.model.GeneratedImage
import com.shlok.ezer.core.model.ImageAspect
import com.shlok.ezer.core.model.ImageCapabilities
import com.shlok.ezer.core.model.ImageError
import com.shlok.ezer.core.model.ImageReference
import com.shlok.ezer.core.model.ImageRequest
import com.shlok.ezer.core.model.ImageResponse
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.VideoCapabilities
import com.shlok.ezer.core.model.VideoJobStage
import com.shlok.ezer.core.model.VideoModelError
import com.shlok.ezer.core.screen.visual.Shots
import com.shlok.ezer.core.tool.ArgError
import com.shlok.ezer.core.tool.Args
import com.shlok.ezer.core.tool.EvidenceLog
import com.shlok.ezer.core.tool.ToolConfig
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

internal fun newTestContext(visionEnabled: Boolean = false): ToolContext = ToolContext(
    config = ToolConfig(
        visionEnabled = visionEnabled,
        skills = null,
        recordFrames = false,
        vision = null,
        inlineScreen = false,
        adaptiveVision = false,
        memory = null,
        profile = null,
        utterances = null,
        conversationId = "c1",
        imageOps = null,
    ),
    evidence = EvidenceLog(),
    tools = ToolIndex(VideoGroup.tools + ImageGroup.tools + AudioGroup.tools + TranscribeGroup.tools + DeviceFilesGroup.tools),
    scripts = null,
    shots = Shots(),
)

class VideoAndImageEngineTest {

    private class FakeVideoPort : VideoPort {
        override suspend fun info(path: String) = VideoInfo(path, 5000L, 1280, 720, "video/mp4", 1024L, true)
        override suspend fun frames(path: String, count: Int) = List(count) { VideoFrame(it * 500L, byteArrayOf(1, 2, 3)) }
        override suspend fun saveToMovies(path: String, name: String?) = SavedVideo(name ?: "vid.mp4", "content://movies/1", 1024L)
    }

    private class FakeVideoGenPort(
        val calls: AtomicInteger = AtomicInteger(0),
        private val onCall: suspend (VideoGenerationRequest, suspend (VideoJobStage) -> Unit) -> VideoTake = { req, onStage ->
            onStage(VideoJobStage.Submitted)
            VideoTake("/workspace/out/v.mp4", req.durationSec * 1000L, 1280, 720, byteArrayOf(9, 8))
        },
    ) : VideoGenerationPort {
        override val modelName = "fake-vid"
        override val capabilities = VideoCapabilities(
            durations = 4..10,
            aspects = setOf("16:9", "9:16"),
            resolutions = setOf("720p"),
        )
        override suspend fun generate(request: VideoGenerationRequest, onStage: suspend (VideoJobStage) -> Unit): VideoTake {
            calls.incrementAndGet()
            return onCall(request, onStage)
        }
    }

    private class FakeImagePort(
        val calls: AtomicInteger = AtomicInteger(0),
        val supportsEdit: Boolean = true,
        private val onGenerate: suspend (ImageRequest) -> ImageResponse = { req ->
            ImageResponse(List(req.count) { i -> GeneratedImage(byteArrayOf(1, 2, 3), "image/png", 512, 512, "rev-$i") })
        },
        private val onStore: suspend (GeneratedImage, String?, String, Int) -> StoredImage = { _, name, _, idx ->
            StoredImage("/workspace/out/images/${name ?: "img"}-$idx.png", 3, 512, 512)
        },
    ) : ImagePort {
        private val storeIdx = AtomicInteger(0)
        override val modelName = "fake-img"
        override val capabilities = ImageCapabilities(
            supportsEdit = supportsEdit,
            maxReferences = 4,
            maxCount = 4,
            aspects = setOf(ImageAspect.Square, ImageAspect.Wide),
        )
        override suspend fun generate(request: ImageRequest): ImageResponse {
            calls.incrementAndGet()
            return onGenerate(request)
        }
        override suspend fun readReference(path: String) = ImageReference(byteArrayOf(1, 2), "image/png")
        override suspend fun store(image: GeneratedImage, nameHint: String?, prompt: String): StoredImage =
            onStore(image, nameHint, prompt, storeIdx.incrementAndGet())
        override suspend fun saveToGallery(path: String, name: String?) = SavedImage(name ?: "pic.png", "content://gallery/1", 100L)
    }

    @Test
    fun allVideoToolsWorkFromCapabilityToolsList() = runBlocking {
        val gen = FakeVideoGenPort()
        val cap = VideoCapability(FakeVideoPort(), gen, maxPerTask = 1, defaultDuration = 60, defaultAspect = "16:9", defaultResolution = "720p")
        val ctx = newTestContext(visionEnabled = true)
        cap.onTaskStart(ctx)
        val byName = cap.tools().associateBy { it.name }
        assertEquals(setOf("video_frames", "video_info", "video_save", "video_generate"), byName.keys)

        val framesRes = byName.getValue("video_frames").execute(Args(byName.getValue("video_frames").def, buildJsonObject { put("path", "/workspace/a.mp4"); put("count", 3) }), ctx)
        assertEquals(3, framesRes.content["count"]!!.jsonPrimitive.int)
        assertNotNull(framesRes.image)

        val infoRes = byName.getValue("video_info").execute(Args(byName.getValue("video_info").def, buildJsonObject { put("path", "/workspace/a.mp4") }), ctx)
        assertEquals(1280, infoRes.content["width"]!!.jsonPrimitive.int)

        val saveRes = byName.getValue("video_save").execute(Args(byName.getValue("video_save").def, buildJsonObject { put("path", "/workspace/a.mp4"); put("name", "out.mp4") }), ctx)
        assertEquals("out.mp4", saveRes.content["savedAs"]!!.jsonPrimitive.content)

        // Default duration 60 clamps to nearest supported (10).
        val genRes = byName.getValue("video_generate").execute(Args(byName.getValue("video_generate").def, buildJsonObject { put("prompt", "a wave") }), ctx)
        assertTrue(genRes.content["ok"]!!.jsonPrimitive.boolean)
        assertEquals(10_000, genRes.content["durationMs"]!!.jsonPrimitive.int)
        assertEquals(1, gen.calls.get())
    }

    @Test
    fun videoF4BadFirstFrameDoesNotConsumeAllowance() = runBlocking {
        val gen = FakeVideoGenPort()
        val cap = VideoCapability(FakeVideoPort(), gen, maxPerTask = 1)
        val ctx = newTestContext()
        cap.onTaskStart(ctx)
        val tool = cap.tools().first { it.name == "video_generate" }

        for (bad in listOf("", "/tmp/a.png", "/workspace/../secret.png")) {
            val err = runCatching {
                tool.execute(Args(tool.def, buildJsonObject { put("prompt", "x"); put("first_frame_path", bad) }), ctx)
            }.exceptionOrNull()
            assertTrue("Expected ArgError for '$bad', got $err", err is ArgError)
            assertTrue(err!!.message.orEmpty().contains("first_frame_path"))
        }
        assertEquals(0, gen.calls.get())

        val ok = tool.execute(Args(tool.def, buildJsonObject { put("prompt", "valid") }), ctx)
        assertTrue(ok.content["ok"]!!.jsonPrimitive.boolean)
        assertEquals(1, gen.calls.get())
    }

    @Test
    fun videoConcurrentCallsWithLimitOneAllowExactlyOne() = runBlocking {
        val gen = FakeVideoGenPort(onCall = { req, onStage ->
            onStage(VideoJobStage.Submitted)
            delay(50L)
            VideoTake("/workspace/v.mp4", req.durationSec * 1000L, 1280, 720)
        })
        val cap = VideoCapability(FakeVideoPort(), gen, maxPerTask = 1)
        val ctx = newTestContext()
        cap.onTaskStart(ctx)
        val tool = cap.tools().first { it.name == "video_generate" }
        val results = (1..2).map {
            async { tool.execute(Args(tool.def, buildJsonObject { put("prompt", "cat $it") }), ctx).content }
        }.awaitAll()
        assertEquals(1, results.count { it["ok"]!!.jsonPrimitive.boolean })
        assertEquals(1, results.count { it["error"]?.jsonPrimitive?.content == "task_video_limit_reached" })
        assertEquals(1, gen.calls.get())
    }

    @Test
    fun videoCancelBeforeSubmitRefundsAndAfterSubmitKeepsUsed() = runBlocking {
        val genBefore = FakeVideoGenPort(onCall = { _, _ -> throw CancellationException("cancelled early") })
        val cap1 = VideoCapability(FakeVideoPort(), genBefore, maxPerTask = 1)
        val ctx1 = newTestContext()
        cap1.onTaskStart(ctx1)
        val t1 = cap1.tools().first { it.name == "video_generate" }
        assertTrue(runCatching { t1.execute(Args(t1.def, buildJsonObject { put("prompt", "x") }), ctx1) }.exceptionOrNull() is CancellationException)
        assertEquals(0, ctx1[VideoCapability.KEY]!!.allowance.used)

        val genAfter = FakeVideoGenPort(onCall = { _, onStage ->
            onStage(VideoJobStage.Submitted)
            throw CancellationException("cancelled late")
        })
        val cap2 = VideoCapability(FakeVideoPort(), genAfter, maxPerTask = 1)
        val ctx2 = newTestContext()
        cap2.onTaskStart(ctx2)
        val t2 = cap2.tools().first { it.name == "video_generate" }
        assertTrue(runCatching { t2.execute(Args(t2.def, buildJsonObject { put("prompt", "x") }), ctx2) }.exceptionOrNull() is CancellationException)
        assertEquals(1, ctx2[VideoCapability.KEY]!!.allowance.used)
    }

    @Test
    fun videoErrorsFollowExactRefundRules() = runBlocking {
        val cases = listOf(
            VideoModelError.Failed("boom") to true,
            VideoModelError.Unsupported("no") to true,
            VideoModelError.Timeout("slow") to false,
            VideoModelError.Unconfirmed(RuntimeException("drop")) to false,
            VideoModelError.BadResponse("garbled") to false,
            ModelError.Auth() to true,
            ModelError.QuotaExceeded() to true,
            ModelError.RateLimited(1000) to true,
            ModelError.ContentRefused() to true,
            ModelError.Network() to false,
            ModelError.Server(502) to false,
        )
        for ((err, shouldRefund) in cases) {
            val gen = FakeVideoGenPort(onCall = { _, onStage ->
                onStage(VideoJobStage.Submitted)
                throw err
            })
            val cap = VideoCapability(FakeVideoPort(), gen, maxPerTask = 1)
            val ctx = newTestContext()
            cap.onTaskStart(ctx)
            val tool = cap.tools().first { it.name == "video_generate" }
            val res = tool.execute(Args(tool.def, buildJsonObject { put("prompt", "p") }), ctx).content
            assertFalse(res["ok"]!!.jsonPrimitive.boolean)
            val expectedUsed = if (shouldRefund) 0 else 1
            assertEquals("Wrong allowance state for ${err::class.simpleName}", expectedUsed, ctx[VideoCapability.KEY]!!.allowance.used)
        }
    }

    @Test
    fun imageF3BlankNameAllowedAndOverlongNameRejectedBeforePaying() = runBlocking {
        val port = FakeImagePort()
        val cap = ImageCapability(port, saveEnabled = true, askBeforeSave = true, maxPerTask = 2)
        val ctx = newTestContext()
        cap.onTaskStart(ctx)
        val byName = cap.tools().associateBy { it.name }
        val gen = byName.getValue("image_generate")

        val tooLong = runCatching {
            gen.execute(Args(gen.def, buildJsonObject { put("prompt", "cat"); put("name", "a".repeat(121)) }), ctx)
        }.exceptionOrNull()
        assertTrue(tooLong is ArgError)
        assertEquals(0, port.calls.get())
        assertEquals(0, ctx[ImageCapability.KEY]!!.allowance.used)

        val blankOk = gen.execute(Args(gen.def, buildJsonObject { put("prompt", "cat"); put("name", "") }), ctx).content
        assertTrue(blankOk["ok"]!!.jsonPrimitive.boolean)
        assertEquals(1, port.calls.get())

        val saveTool = byName.getValue("image_save")
        val confirm = saveTool.askFirst(buildJsonObject { put("path", "/workspace/out/images/a.png") })
        assertNotNull(confirm)
        assertEquals("ezer:gallery", confirm!!.app)

        val noAskCap = ImageCapability(port, saveEnabled = true, askBeforeSave = false)
        assertNull(noAskCap.tools().first { it.name == "image_save" }.askFirst(buildJsonObject { put("path", "/workspace/a.png") }))
    }

    @Test
    fun imageF6RefundsOnlyProvenUnbilledErrors() = runBlocking {
        val cases = listOf(
            ModelError.Auth() to true,
            ModelError.QuotaExceeded() to true,
            ModelError.RateLimited(1000) to true,
            ModelError.ContentRefused() to true,
            ModelError.ModelNotFound("x") to true,
            ImageError.Unsupported("no") to true,
            ModelError.Network() to false,
            ModelError.Server(500) to false,
            ImageError.NotFetched(ModelError.Network()) to false,
        )
        for ((err, shouldRefund) in cases) {
            val port = FakeImagePort(onGenerate = { throw err })
            val cap = ImageCapability(port, maxPerTask = 2)
            val ctx = newTestContext()
            cap.onTaskStart(ctx)
            val tool = cap.tools().first { it.name == "image_generate" }
            val res = tool.execute(Args(tool.def, buildJsonObject { put("prompt", "cat") }), ctx).content
            assertFalse(res["ok"]!!.jsonPrimitive.boolean)
            assertEquals("Wrong allowance for ${err::class.simpleName}", if (shouldRefund) 0 else 1, ctx[ImageCapability.KEY]!!.allowance.used)
        }
    }

    @Test
    fun imagePartialStoreFailureStillReportsStoredImages() = runBlocking {
        val port = FakeImagePort(
            onStore = { _, _, _, idx ->
                if (idx == 2) throw RuntimeException("disk full")
                StoredImage("/workspace/out/images/ok-$idx.png", 3, 512, 512)
            },
        )
        val cap = ImageCapability(port, maxPerTask = 4)
        val ctx = newTestContext()
        cap.onTaskStart(ctx)
        val tool = cap.tools().first { it.name == "image_generate" }
        val res = tool.execute(Args(tool.def, buildJsonObject { put("prompt", "dogs"); put("count", 3) }), ctx).content
        assertTrue(res["ok"]!!.jsonPrimitive.boolean)
        assertEquals(1, res["images"]!!.jsonArray.size)
        assertTrue(res["warning"]!!.jsonPrimitive.content.contains("image 2 of 3"))
    }

    @Test
    fun imageEditWorksAndChecksPathsAndConcurrency() = runBlocking {
        val port = FakeImagePort(onGenerate = { req ->
            delay(40L)
            ImageResponse(listOf(GeneratedImage(byteArrayOf(1, 2), "image/png", 512, 512)))
        })
        val cap = ImageCapability(port, maxPerTask = 1)
        val ctx = newTestContext()
        cap.onTaskStart(ctx)
        val edit = cap.tools().first { it.name == "image_edit" }

        val bad = runCatching {
            edit.execute(Args(edit.def, buildJsonObject {
                put("paths", JsonArray(listOf(JsonPrimitive("/tmp/bad.png"))))
                put("prompt", "fix")
            }), ctx)
        }.exceptionOrNull()
        assertTrue(bad is ArgError)
        assertEquals(0, port.calls.get())

        val pair = (1..2).map {
            async {
                edit.execute(Args(edit.def, buildJsonObject {
                    put("paths", JsonArray(listOf(JsonPrimitive("/workspace/in.png"))))
                    put("prompt", "fix $it")
                }), ctx).content
            }
        }.awaitAll()
        assertEquals(1, pair.count { it["ok"]!!.jsonPrimitive.boolean })
        assertEquals(1, pair.count { it["error"]?.jsonPrimitive?.content == "task_image_limit_reached" })
    }
}
