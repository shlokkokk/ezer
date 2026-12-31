package com.shlok.ezer.core.cap.video

import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.media.SavedVideo
import com.shlok.ezer.core.media.VideoFrame
import com.shlok.ezer.core.media.VideoGenerationPort
import com.shlok.ezer.core.media.VideoGenerationRequest
import com.shlok.ezer.core.media.VideoInfo
import com.shlok.ezer.core.media.VideoPort
import com.shlok.ezer.core.media.VideoTake
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.VideoCapabilities
import com.shlok.ezer.core.model.VideoJobStage
import com.shlok.ezer.core.model.VideoModelError
import com.shlok.ezer.core.model.VideoRequest
import com.shlok.ezer.core.screen.vision.LocScreen
import com.shlok.ezer.core.tool.ActionPass
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoGenerationTest {
    private class FakePort : VideoPort {
        override suspend fun info(path: String) = VideoInfo(path, 5_000, 1280, 720, "video/mp4", 1_000_000, true)
        override suspend fun frames(path: String, count: Int) = emptyList<VideoFrame>()
        override suspend fun saveToMovies(path: String, name: String?) = SavedVideo("Movies/Ezer/x.mp4", "content://x", 1_000_000)
    }

    private class FakeGeneration(
        override val capabilities: VideoCapabilities = VideoCapabilities(durations = 4..30, resolutions = setOf("480p", "720p", "1080p")),
        private val fail: Throwable? = null,
        private val failOnlyFirst: Boolean = false,
        
        private val failAfterSubmit: Boolean = false,
    ) : VideoGenerationPort {
        var last: VideoGenerationRequest? = null
        var calls = 0
        override val modelName = "fake-video"
        override suspend fun generate(request: VideoGenerationRequest, onStage: suspend (VideoJobStage) -> Unit): VideoTake {
            calls += 1
            last = request
            val failing = fail != null && (!failOnlyFirst || calls == 1)
            if (!failing || failAfterSubmit) onStage(VideoJobStage.Submitted)
            if (failing) throw fail!!
            return VideoTake("/workspace/out/video/take.mp4", 5_000, 1280, 720, byteArrayOf(9, 8, 7))
        }
    }

    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

    private fun dispatcher(generation: VideoGenerationPort?, max: Int = 1, vision: Boolean = true) =
        toolDispatcher(LocScreen(), visionEnabled = vision, video = FakePort(), videoGeneration = generation, videoMaxPerTask = max)

    @Test fun generateRunsThroughThePortAndAttachesThePoster() = runTest {
        val gen = FakeGeneration()
        val r = dispatcher(gen).execute(
            Part.ToolCall("c", "video_generate", """{"prompt":"a cat surfing","durationSec":6,"aspect":"9:16","resolution":"1080p"}"""),
            ActionPass(),
        )
        assertEquals("true", r.content.s("ok"))
        assertEquals("/workspace/out/video/take.mp4", r.content.s("path"))
        assertEquals("fake-video", r.content.s("model"))
        assertEquals(6, gen.last!!.durationSec)
        assertEquals("9:16", gen.last!!.aspect)
        assertEquals("1080p", gen.last!!.resolution)
        assertEquals(1, r.images.size)
    }

    @Test fun posterIsNotAttachedWhenTheModelCannotSee() = runTest {
        val r = dispatcher(FakeGeneration(), vision = false).execute(
            Part.ToolCall("c", "video_generate", """{"prompt":"a cat"}"""), ActionPass(),
        )
        assertEquals("true", r.content.s("ok"))
        assertTrue(r.images.isEmpty())
    }

    @Test fun defaultsComeFromTheCapability() = runTest {
        val gen = FakeGeneration()
        val d = dispatcher(gen)
        d.execute(Part.ToolCall("c", "video_generate", """{"prompt":"a cat"}"""), ActionPass())
        assertEquals(5, gen.last!!.durationSec)
        assertEquals("16:9", gen.last!!.aspect)
        assertEquals("720p", gen.last!!.resolution)
    }

    @Test fun settingsDefaultsOutsideTheModelRangeFallBackToWhatItSupports() = runTest {
        val gen = FakeGeneration(VideoCapabilities(durations = 4..10, aspects = setOf("9:16"), resolutions = setOf("720p")))
        val d = toolDispatcher(LocScreen(), visionEnabled = true, video = FakePort(), videoGeneration = gen,
            videoDurationSec = 60, videoAspect = "16:9", videoResolution = "4k")
        assertEquals("true", d.execute(Part.ToolCall("c", "video_generate", """{"prompt":"a cat"}"""), ActionPass()).content.s("ok"))
        assertEquals(10, gen.last!!.durationSec)
        assertEquals("9:16", gen.last!!.aspect)
        assertEquals("720p", gen.last!!.resolution)
    }

    @Test fun refusedWhenOverThePerTaskAllowance() = runTest {
        val gen = FakeGeneration()
        val d = dispatcher(gen)
        assertEquals("true", d.execute(Part.ToolCall("c", "video_generate", """{"prompt":"one"}"""), ActionPass()).content.s("ok"))
        val second = d.execute(Part.ToolCall("c", "video_generate", """{"prompt":"two"}"""), ActionPass()).content
        assertEquals("task_video_limit_reached", second.s("error"))
        assertEquals(1, gen.calls)
    }

    @Test fun aFailedJobRefundsTheAllowance() = runTest {
        val gen = FakeGeneration(fail = VideoModelError.Failed("service said no"), failOnlyFirst = true)
        val d = dispatcher(gen)
        val first = d.execute(Part.ToolCall("c", "video_generate", """{"prompt":"one"}"""), ActionPass()).content
        assertEquals("video_generation_failed", first.s("error"))
        assertEquals("true", d.execute(Part.ToolCall("c", "video_generate", """{"prompt":"two"}"""), ActionPass()).content.s("ok"))
    }

    @Test fun unsupportedArgumentsAreRejectedBeforeCallingTheService() = runTest {
        val gen = FakeGeneration(VideoCapabilities(durations = 4..10, aspects = setOf("16:9"), resolutions = setOf("720p")))
        val d = dispatcher(gen)
        assertEquals("invalid_arguments", d.execute(Part.ToolCall("c", "video_generate", """{"prompt":"x","durationSec":30}"""), ActionPass()).content.s("error"))
        assertEquals("invalid_arguments", d.execute(Part.ToolCall("c", "video_generate", """{"prompt":"x","aspect":"1:1"}"""), ActionPass()).content.s("error"))
        assertEquals(0, gen.calls)
    }

    @Test fun noGenerationPortMeansNoTool() = runTest {
        val d = dispatcher(null)
        assertFalse("video_generate" in d.definitions().map { it.name })
        assertEquals("unknown_tool", d.execute(Part.ToolCall("c", "video_generate", """{"prompt":"x"}"""), ActionPass()).content.s("error"))
    }

    @Test fun aJobThatTimesOutAfterSubmissionKeepsItsAllowance() = runTest {
        val gen = FakeGeneration(fail = VideoModelError.Timeout("slow"), failAfterSubmit = true)
        val d = dispatcher(gen)
        assertEquals("video_timeout", d.execute(Part.ToolCall("c", "video_generate", """{"prompt":"one"}"""), ActionPass()).content.s("error"))
        assertEquals("task_video_limit_reached", d.execute(Part.ToolCall("c", "video_generate", """{"prompt":"two"}"""), ActionPass()).content.s("error"))
        assertEquals(1, gen.calls)
    }

    @Test fun anUnconfirmedSubmitKeepsItsAllowanceAndSaysNotToRetry() = runTest {
        val gen = FakeGeneration(fail = VideoModelError.Unconfirmed(java.io.IOException("reset")))
        val d = dispatcher(gen)
        val first = d.execute(Part.ToolCall("c", "video_generate", """{"prompt":"one"}"""), ActionPass()).content
        assertEquals("video_submit_unconfirmed", first.s("error"))
        assertEquals("false", first.s("recoverable"))
        assertEquals("task_video_limit_reached", d.execute(Part.ToolCall("c", "video_generate", """{"prompt":"two"}"""), ActionPass()).content.s("error"))
    }

    @Test fun aFailureBeforeSubmissionRefundsTheAllowance() = runTest {
        val gen = FakeGeneration(fail = ModelError.Network(java.io.IOException("offline")), failOnlyFirst = true)
        val d = dispatcher(gen)
        assertEquals("video_network_failed", d.execute(Part.ToolCall("c", "video_generate", """{"prompt":"one"}"""), ActionPass()).content.s("error"))
        assertEquals("true", d.execute(Part.ToolCall("c", "video_generate", """{"prompt":"two"}"""), ActionPass()).content.s("ok"))
    }

    @Test fun aClientErrorPassesTheServiceDetailThrough() = runTest {
        val gen = FakeGeneration(fail = ModelError.Server(400, "InvalidParameter: ratio"))
        val r = dispatcher(gen).execute(Part.ToolCall("c", "video_generate", """{"prompt":"one"}"""), ActionPass()).content
        assertEquals("video_request_rejected", r.s("error"))
        assertTrue(r.s("message").contains("InvalidParameter: ratio"))
    }

    @Test fun aBadFirstFrameDoesNotUseUpTheAllowance() = runTest {
        val gen = FakeGeneration()
        val d = dispatcher(gen)
        listOf("", "/tmp/a.png").forEach { path ->
            val bad = d.execute(Part.ToolCall("c", "video_generate", """{"prompt":"x","first_frame_path":"$path"}"""), ActionPass()).content
            assertEquals("invalid_arguments", bad.s("error"))
        }
        assertEquals("true", d.execute(Part.ToolCall("c", "video_generate", """{"prompt":"x"}"""), ActionPass()).content.s("ok"))
    }
}
