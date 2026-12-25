package com.shlok.ezer.core.engine.media

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.cap.image.ImagePort
import com.shlok.ezer.core.cap.image.SavedImage
import com.shlok.ezer.core.cap.image.StoredImage
import com.shlok.ezer.core.cap.video.SavedVideo
import com.shlok.ezer.core.cap.video.VideoError
import com.shlok.ezer.core.cap.video.VideoFrame
import com.shlok.ezer.core.cap.video.VideoGenerationPort
import com.shlok.ezer.core.cap.video.VideoGenerationRequest
import com.shlok.ezer.core.cap.video.VideoInfo
import com.shlok.ezer.core.cap.video.VideoPort
import com.shlok.ezer.core.cap.video.VideoTake
import com.shlok.ezer.core.model.BackupStopped
import com.shlok.ezer.core.model.GeneratedImage
import com.shlok.ezer.core.model.ImageAspect
import com.shlok.ezer.core.model.ImageCapabilities
import com.shlok.ezer.core.model.ImageError
import com.shlok.ezer.core.model.ImageReference
import com.shlok.ezer.core.model.ImageRequest
import com.shlok.ezer.core.model.ImageResponse
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.net.ProxyFailure
import com.shlok.ezer.core.model.VideoCapabilities
import com.shlok.ezer.core.model.VideoJobStage
import com.shlok.ezer.core.model.VideoModelError
import com.shlok.ezer.core.screen.visual.Shots
import com.shlok.ezer.core.tool.ArgError
import com.shlok.ezer.core.tool.Args
import com.shlok.ezer.core.tool.EvidenceLog
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolConfig
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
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
        override suspend fun frames(path: String, count: Int) = List(count) { VideoFrame(it * 500L, byteArrayOf(it.toByte(), 2, 3)) }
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
        override val capabilities = VideoCapabilities(durations = 4..10, aspects = setOf("16:9", "9:16"), resolutions = setOf("720p"))
        override suspend fun generate(request: VideoGenerationRequest, onStage: suspend (VideoJobStage) -> Unit): VideoTake {
            calls.incrementAndGet()
            return onCall(request, onStage)
        }
    }

    private class FakeImagePort(
        val calls: AtomicInteger = AtomicInteger(0),
        val supportsEdit: Boolean = true,
        private val onGenerate: suspend (ImageRequest) -> ImageResponse = { req ->
            ImageResponse(List(req.count) { i -> GeneratedImage(byteArrayOf(i.toByte(), 2, 3), "image/png", 512, 512, "rev-$i") })
        },
        private val onStore: suspend (GeneratedImage, String?, String, Int) -> StoredImage = { _, name, _, idx ->
            StoredImage("/workspace/out/images/${name ?: "img"}-$idx.png", 3, 512, 512)
        },
    ) : ImagePort {
        private val storeIdx = AtomicInteger(0)
        override val modelName = "fake-img"
        override val capabilities = ImageCapabilities(supportsEdit = supportsEdit, maxReferences = 4, maxCount = 4, aspects = setOf(ImageAspect.Square, ImageAspect.Wide))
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
    fun videoFramesReturnsAllFramesAndMetadataAndSaveReturnsPath() = runBlocking {
        val gen = FakeVideoGenPort()
        val cap = VideoCapability(FakeVideoPort(), gen, maxPerTask = 1, defaultDuration = 60, defaultAspect = "16:9", defaultResolution = "720p")
        val ctx = newTestContext(visionEnabled = true)
        cap.onTaskStart(ctx)
        val byName = cap.tools().associateBy { it.name }

        // Repair points 4 & 18: ALL frames in images, width/height/durationMs/hasAudio/vision fields.
        val framesRes = byName.getValue("video_frames").execute(Args(byName.getValue("video_frames").def, buildJsonObject { put("path", "/workspace/a.mp4"); put("count", 3) }), ctx)
        assertEquals(3, framesRes.images.size)
        assertEquals(1280, framesRes.content["width"]!!.jsonPrimitive.int)
        assertEquals(720, framesRes.content["height"]!!.jsonPrimitive.int)
        assertEquals(5000, framesRes.content["durationMs"]!!.jsonPrimitive.int)
        assertTrue(framesRes.content["hasAudio"]!!.jsonPrimitive.boolean)
        assertTrue(framesRes.content["vision"]!!.jsonPrimitive.boolean)
        assertNull(framesRes.content["visionEnabled"])
        assertNull(framesRes.content["count"])

        val saveRes = byName.getValue("video_save").execute(Args(byName.getValue("video_save").def, buildJsonObject { put("path", "/workspace/a.mp4"); put("name", "out.mp4") }), ctx)
        assertEquals("/workspace/a.mp4", saveRes.content["path"]!!.jsonPrimitive.content)
        assertEquals("out.mp4", saveRes.content["savedAs"]!!.jsonPrimitive.content)

        // Repair point 5: Risk.Write for video_generate.
        assertEquals(Risk.Write, byName.getValue("video_generate").risk)
    }

    @Test
    fun videoPoint10RefundsBeforeSubmittedExceptUnconfirmedAndAfterSubmittedOnlyFailed() = runBlocking {
        // Before Submitted: refund Network, Timeout, BadResponse, BackupStopped; DO NOT refund Unconfirmed.
        val beforeCases = listOf(
            ModelError.Network() to true,
            VideoModelError.Timeout("t") to true,
            VideoModelError.BadResponse("b") to true,
            BackupStopped(ModelError.Auth(), "m1") to true,
            VideoModelError.Unconfirmed(RuntimeException("drop")) to false,
        )
        for ((err, shouldRefund) in beforeCases) {
            val gen = FakeVideoGenPort(onCall = { _, _ -> throw err })
            val cap = VideoCapability(FakeVideoPort(), gen, maxPerTask = 1)
            val ctx = newTestContext()
            cap.onTaskStart(ctx)
            val tool = cap.tools().first { it.name == "video_generate" }
            tool.execute(Args(tool.def, buildJsonObject { put("prompt", "p") }), ctx)
            assertEquals("Before submit ${err::class.simpleName}", if (shouldRefund) 0 else 1, ctx[VideoCapability.KEY]!!.allowance.used)
        }

        // After Submitted: refund ONLY VideoModelError.Failed.
        val afterCases = listOf(
            VideoModelError.Failed("f") to true,
            VideoModelError.Timeout("t") to false,
            VideoModelError.BadResponse("b") to false,
            VideoModelError.Unconfirmed(RuntimeException("drop")) to false,
            ModelError.Network() to false,
            ModelError.Server(502) to false,
            BackupStopped(ModelError.Auth(), "m1") to false,
        )
        for ((err, shouldRefund) in afterCases) {
            val gen = FakeVideoGenPort(onCall = { _, onStage ->
                onStage(VideoJobStage.Submitted)
                throw err
            })
            val cap = VideoCapability(FakeVideoPort(), gen, maxPerTask = 1)
            val ctx = newTestContext()
            cap.onTaskStart(ctx)
            val tool = cap.tools().first { it.name == "video_generate" }
            val res = tool.execute(Args(tool.def, buildJsonObject { put("prompt", "p") }), ctx).content
            if (err is BackupStopped) assertEquals("video_stopped_by_user", res["error"]!!.jsonPrimitive.content)
            assertEquals("After submit ${err::class.simpleName}", if (shouldRefund) 0 else 1, ctx[VideoCapability.KEY]!!.allowance.used)
        }
    }

    @Test
    fun imageAllPicturesReturnedAndApprovalRiskMatchesSpec() = runBlocking {
        val port = FakeImagePort()
        val cap = ImageCapability(port, saveEnabled = true, askBeforeSave = true, maxPerTask = 4)
        val ctx = newTestContext(visionEnabled = true)
        cap.onTaskStart(ctx)
        val byName = cap.tools().associateBy { it.name }
        val gen = byName.getValue("image_generate")

        assertEquals(Risk.Write, gen.risk)
        val res = gen.execute(Args(gen.def, buildJsonObject { put("prompt", "cats"); put("count", 3) }), ctx)
        assertEquals(3, res.images.size)

        // Repair point 5: approvalRisk with Change + ConfirmationRequest, askFirst is null.
        val save = byName.getValue("image_save")
        assertNull(save.askFirst(buildJsonObject { put("path", "/workspace/a.png") }))
        val approval = save.approvalRisk(buildJsonObject { put("path", "/workspace/a.png"); put("name", "pic.png") })!!
        assertEquals(ActionRisk.Change, approval.level)
        assertEquals("ezer:gallery", approval.ask?.app)
        assertEquals("Save image to gallery: pic.png", approval.ask?.content)
        assertEquals("", approval.ask?.target)

        val saveRes = save.execute(Args(save.def, buildJsonObject { put("path", "/workspace/a.png") }), ctx).content
        assertEquals("/workspace/a.png", saveRes["path"]!!.jsonPrimitive.content)
    }

    @Test
    fun imagePoints7_8_9ErrorsAndAllowanceRules() = runBlocking {
        val cases = listOf(
            // Error -> (expectedCode, expectedRecoverable, shouldRefund)
            Triple(BackupStopped(ModelError.Network(), "m1"), "image_stopped_by_user", false to false),
            Triple(BackupStopped(ModelError.Auth(), "m1"), "image_stopped_by_user", false to true),
            Triple(ModelError.Network(), "image_unconfirmed", false to false),
            Triple(ModelError.Proxy(ProxyFailure.Unreachable), "image_network_failed", true to true),
            Triple(ImageError.NotFetched(ModelError.Network()), "image_bad_response", true to false),
            Triple(ImageError.BadImage("corrupt"), "image_bad_response", true to false),
            Triple(ModelError.Server(503), "image_server_error", true to true),
            Triple(ModelError.Server(529), "image_server_error", true to true),
            Triple(ModelError.Server(500), "image_server_error", true to false),
            Triple(ModelError.ChainFailed(ModelError.Auth(), listOf("a" to ModelError.Auth(), "b" to ModelError.Server(503))), "image_auth_failed", false to true),
            Triple(ModelError.ChainFailed(ModelError.Auth(), listOf("a" to ModelError.Auth(), "b" to ModelError.Network())), "image_auth_failed", false to false),
        )
        for ((err, code, recRefund) in cases) {
            val port = FakeImagePort(onGenerate = { throw err })
            val cap = ImageCapability(port, maxPerTask = 2)
            val ctx = newTestContext()
            cap.onTaskStart(ctx)
            val tool = cap.tools().first { it.name == "image_generate" }
            val res = tool.execute(Args(tool.def, buildJsonObject { put("prompt", "p") }), ctx).content
            assertEquals("Code mismatch for $err", code, res["error"]!!.jsonPrimitive.content)
            assertEquals("Recoverable mismatch for $err", recRefund.first, res["recoverable"]!!.jsonPrimitive.boolean)
            assertEquals("Allowance mismatch for $err", if (recRefund.second) 0 else 1, ctx[ImageCapability.KEY]!!.allowance.used)
        }

        // Empty list stays used (point 9).
        val emptyPort = FakeImagePort(onGenerate = { ImageResponse(emptyList()) })
        val capEmpty = ImageCapability(emptyPort, maxPerTask = 2)
        val ctxEmpty = newTestContext()
        capEmpty.onTaskStart(ctxEmpty)
        val tEmpty = capEmpty.tools().first { it.name == "image_generate" }
        val rEmpty = tEmpty.execute(Args(tEmpty.def, buildJsonObject { put("prompt", "p") }), ctxEmpty).content
        assertEquals("image_bad_response", rEmpty["error"]!!.jsonPrimitive.content)
        assertEquals(1, ctxEmpty[ImageCapability.KEY]!!.allowance.used)
    }

    @Test
    fun videoAndImageConcurrencyAndPartialStore() = runBlocking {
        val gen = FakeVideoGenPort(onCall = { req, onStage ->
            onStage(VideoJobStage.Submitted)
            delay(40L)
            VideoTake("/workspace/v.mp4", 1000L, 640, 480)
        })
        val vCap = VideoCapability(FakeVideoPort(), gen, maxPerTask = 1)
        val vCtx = newTestContext()
        vCap.onTaskStart(vCtx)
        val vTool = vCap.tools().first { it.name == "video_generate" }
        val vRes = (1..2).map { async { vTool.execute(Args(vTool.def, buildJsonObject { put("prompt", "p$it") }), vCtx).content } }.awaitAll()
        assertEquals(1, vRes.count { it["ok"]!!.jsonPrimitive.boolean })
        assertEquals(1, vRes.count { it["error"]?.jsonPrimitive?.content == "task_video_limit_reached" })

        val imgPort = FakeImagePort(onStore = { _, _, _, idx ->
            if (idx == 2) throw RuntimeException("disk full")
            StoredImage("/workspace/out/images/ok-$idx.png", 3, 512, 512)
        })
        val iCap = ImageCapability(imgPort, maxPerTask = 4)
        val iCtx = newTestContext()
        iCap.onTaskStart(iCtx)
        val iTool = iCap.tools().first { it.name == "image_generate" }
        val iRes = iTool.execute(Args(iTool.def, buildJsonObject { put("prompt", "dogs"); put("count", 3) }), iCtx).content
        assertTrue(iRes["ok"]!!.jsonPrimitive.boolean)
        assertEquals(1, iRes["images"]!!.jsonArray.size)
        assertTrue(iRes["warning"]!!.jsonPrimitive.content.contains("image 2 of 3"))
    }
}
