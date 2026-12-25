package com.shlok.ezer.core.engine.media

import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.VideoCapabilities
import com.shlok.ezer.core.model.VideoJobStage
import com.shlok.ezer.core.model.VideoModelError
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.ArgError
import com.shlok.ezer.core.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.int
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.tool.str
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

const val VIDEO = "video"

class VideoInfo(
    val path: String,
    val durationMs: Long?,
    val width: Int,
    val height: Int,
    val mime: String,
    val bytes: Long,
    val hasAudio: Boolean,
)

class VideoFrame(val atMs: Long, val jpeg: ByteArray)

class SavedVideo(val savedAs: String, val uri: String, val bytes: Long)

interface VideoPort {
    suspend fun info(path: String): VideoInfo
    suspend fun frames(path: String, count: Int): List<VideoFrame>
    suspend fun saveToMovies(path: String, name: String?): SavedVideo
}

sealed class VideoError(message: String) : Exception(message) {
    class Unsupported(message: String) : VideoError(message)
    class TooLarge(val bytes: Long) : VideoError("video is too large")
    class BadVideo(message: String) : VideoError(message)
}

class VideoTake(
    val path: String,
    val durationMs: Long?,
    val width: Int,
    val height: Int,
    val poster: ByteArray? = null,
)

class VideoGenerationRequest(
    val prompt: String,
    val durationSec: Int,
    val aspect: String,
    val resolution: String,
    val firstFramePath: String? = null,
)

interface VideoGenerationPort {
    val modelName: String
    val capabilities: VideoCapabilities
    suspend fun generate(
        request: VideoGenerationRequest,
        onStage: suspend (VideoJobStage) -> Unit = {},
    ): VideoTake
}

internal class VideoState(
    val port: VideoPort,
    val generation: VideoGenerationPort?,
    val allowance: MediaShared.TaskAllowance,
    val defaultDuration: Int,
    val defaultAspect: String,
    val defaultResolution: String,
)

internal class VideoCapability(
    private val port: VideoPort,
    private val generation: VideoGenerationPort? = null,
    private val maxPerTask: Int = 1,
    private val defaultDuration: Int = 5,
    private val defaultAspect: String = "16:9",
    private val defaultResolution: String = "720p",
) : Capability {
    override val id: String = VIDEO
    private val allowance = MediaShared.TaskAllowance(maxPerTask.coerceAtLeast(0))

    override fun status(): CapabilityStatus = CapabilityStatus.Available

    override fun tools(): List<AgentTool> = VideoGroup.tools

    override fun sections(env: PromptEnv): List<String> = emptyList()

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = VideoState(port, generation, allowance, defaultDuration, defaultAspect, defaultResolution)
    }

    companion object {
        val KEY = CapabilityKey<VideoState>("engine_video_state")
    }
}

private val videoFramesDef = ToolDef(
    name = "video_frames",
    description = "Extract evenly spaced frames from a video in /workspace/.",
    props = mapOf(
        "path" to str("Video path under /workspace/."),
        "count" to int("Number of frames to extract (1-12, default 6).", min = 1, max = 12),
    ),
    required = listOf("path"),
)

private val videoInfoDef = ToolDef(
    name = "video_info",
    description = "Inspect metadata (duration, dimensions, mime, size, audio) for a video in /workspace/.",
    props = mapOf("path" to str("Video path under /workspace/.")),
    required = listOf("path"),
)

private val videoSaveDef = ToolDef(
    name = "video_save",
    description = "Save a video from /workspace/ to the phone's Movies folder.",
    props = mapOf(
        "path" to str("Video path under /workspace/."),
        "name" to str("Optional output filename (up to 120 chars)."),
    ),
    required = listOf("path"),
)

private val videoGenerateDef = ToolDef(
    name = "video_generate",
    description = "Generate a video with the configured paid video model and save it to /workspace/.",
    props = mapOf(
        "prompt" to str("Video generation prompt (up to 4000 chars)."),
        "durationSec" to int("Duration in seconds (1-60).", min = 1, max = 60),
        "aspect" to str("Aspect ratio such as 16:9, 9:16, 1:1."),
        "resolution" to str("Resolution such as 480p, 720p, 1080p."),
        "first_frame_path" to str("Optional first-frame image path under /workspace/."),
        "name" to str("Optional output filename (up to 120 chars)."),
    ),
    required = listOf("prompt"),
)

internal object VideoFramesTool : AgentTool {
    override val def = videoFramesDef
    override val verb = Verb.VideoFrames
    override val capability = VIDEO
    override val offScreen = true
    override val risk = Risk.Read

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[VideoCapability.KEY] ?: return fail("video_unavailable", "Video port is unavailable.", false)
        val path = MediaShared.requireWorkspacePath(a.str("path", min = 1, max = 500)!!, "path")
        val count = a.int("count", 1, 12) ?: 6
        return try {
            val frames = state.port.frames(path, count)
            if (frames.isEmpty()) return fail("video_bad_media", "No frames could be extracted from the video.")
            val poster = if (ctx.config.visionEnabled) frames.first().jpeg else null
            ToolExecution(
                content = ok {
                    put("path", path)
                    put("count", frames.size)
                    put("visionEnabled", ctx.config.visionEnabled)
                    if (!ctx.config.visionEnabled) {
                        put("note", "Frames extracted, but the active model cannot view images.")
                    }
                    put(
                        "frames",
                        kotlinx.serialization.json.buildJsonArray {
                            for (f in frames) {
                                add(
                                    kotlinx.serialization.json.buildJsonObject {
                                        put("atMs", f.atMs)
                                        put("bytes", f.jpeg.size)
                                    },
                                )
                            }
                        },
                    )
                }.content,
                image = poster,
            )
        } catch (c: CancellationException) {
            throw c
        } catch (e: VideoError.Unsupported) {
            fail("video_unsupported", e.message ?: "Video format unsupported.")
        } catch (e: VideoError.TooLarge) {
            fail("video_too_large", e.message ?: "Video is too large.")
        } catch (e: VideoError.BadVideo) {
            fail("video_bad_media", e.message ?: "Invalid video file.")
        } catch (e: Exception) {
            fail("video_failed", e.message ?: "Could not extract video frames.")
        }
    }
}

internal object VideoInfoTool : AgentTool {
    override val def = videoInfoDef
    override val verb = Verb.VideoInfo
    override val capability = VIDEO
    override val offScreen = true
    override val risk = Risk.Read

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[VideoCapability.KEY] ?: return fail("video_unavailable", "Video port is unavailable.", false)
        val path = MediaShared.requireWorkspacePath(a.str("path", min = 1, max = 500)!!, "path")
        return try {
            val info = state.port.info(path)
            ok {
                put("path", info.path)
                if (info.durationMs != null) put("durationMs", info.durationMs)
                put("width", info.width)
                put("height", info.height)
                put("mime", info.mime)
                put("bytes", info.bytes)
                put("hasAudio", info.hasAudio)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: VideoError.Unsupported) {
            fail("video_unsupported", e.message ?: "Video format unsupported.")
        } catch (e: VideoError.TooLarge) {
            fail("video_too_large", e.message ?: "Video is too large.")
        } catch (e: VideoError.BadVideo) {
            fail("video_bad_media", e.message ?: "Invalid video file.")
        } catch (e: Exception) {
            fail("video_failed", e.message ?: "Could not inspect video.")
        }
    }
}

internal object VideoSaveTool : AgentTool {
    override val def = videoSaveDef
    override val verb = Verb.VideoSave
    override val capability = VIDEO
    override val offScreen = true
    override val risk = Risk.Write

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[VideoCapability.KEY] ?: return fail("video_unavailable", "Video port is unavailable.", false)
        val path = MediaShared.requireWorkspacePath(a.str("path", min = 1, max = 500)!!, "path")
        val name = MediaShared.optionalName(a.o, "name")
        return try {
            val saved = state.port.saveToMovies(path, name)
            ok {
                put("savedAs", saved.savedAs)
                put("uri", saved.uri)
                put("bytes", saved.bytes)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: VideoError.Unsupported) {
            fail("video_unsupported", e.message ?: "Video format unsupported.")
        } catch (e: VideoError.TooLarge) {
            fail("video_too_large", e.message ?: "Video is too large.")
        } catch (e: VideoError.BadVideo) {
            fail("video_bad_media", e.message ?: "Invalid video file.")
        } catch (e: Exception) {
            fail("video_failed", e.message ?: "Could not save video.")
        }
    }
}

internal object VideoGenerateTool : AgentTool {
    override val def = videoGenerateDef
    override val verb = Verb.VideoGenerate
    override val capability = VIDEO
    override val offScreen = true
    override val risk = Risk.External

    override fun available(ctx: ToolContext): Boolean = ctx[VideoCapability.KEY]?.generation != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[VideoCapability.KEY] ?: return fail("video_unavailable", "Video port is unavailable.", false)
        val gen = state.generation ?: return fail("video_unavailable", "No video generation model is configured.", false)
        val caps = gen.capabilities

        // Validate EVERY input BEFORE touching the allowance (fixes F3 & F4).
        val prompt = a.str("prompt", min = 1, max = 4000)!!
        MediaShared.optionalName(a.o, "name")
        val rawFirstFrame = a.o["first_frame_path"]?.let { el ->
            if (el is kotlinx.serialization.json.JsonNull) null
            else {
                val p = el as? kotlinx.serialization.json.JsonPrimitive
                if (p == null || !p.isString) throw ArgError("first_frame_path", "must be a string")
                MediaShared.requireWorkspacePath(p.content, "first_frame_path")
            }
        }
        if (rawFirstFrame != null && !caps.supportsFirstFrame) {
            throw ArgError("first_frame_path", "not supported by ${gen.modelName}")
        }

        val reqRes = a.str("resolution", min = 1, max = 32)
        val resolution = if (reqRes != null) {
            if (reqRes !in caps.resolutions) throw ArgError("resolution", "unsupported value '$reqRes'; allowed: ${caps.resolutions.joinToString()}")
            reqRes
        } else {
            if (state.defaultResolution in caps.resolutions) state.defaultResolution
            else caps.resolutions.firstOrNull() ?: state.defaultResolution
        }

        val reqAspect = a.str("aspect", min = 1, max = 32)
        val aspect = if (reqAspect != null) {
            if (reqAspect !in caps.aspects) throw ArgError("aspect", "unsupported value '$reqAspect'; allowed: ${caps.aspects.joinToString()}")
            reqAspect
        } else {
            if (state.defaultAspect in caps.aspects) state.defaultAspect
            else caps.aspects.firstOrNull() ?: state.defaultAspect
        }

        val allowedDurations = caps.durationsFor(resolution).ifEmpty { caps.durations.toSet() }
        val reqDur = a.int("durationSec", 1, 60)
        val durationSec = if (reqDur != null) {
            if (reqDur !in allowedDurations) {
                throw ArgError("durationSec", "unsupported value $reqDur for $resolution; allowed: ${allowedDurations.sorted().joinToString()}")
            }
            reqDur
        } else {
            if (state.defaultDuration in allowedDurations) state.defaultDuration
            else allowedDurations.minByOrNull { abs(it - state.defaultDuration) } ?: state.defaultDuration
        }

        val usedAfter = state.allowance.reserve(1)
            ?: return fail("task_video_limit_reached", "Video limit for this task (${state.allowance.limit}) has been reached.", false)

        val submitted = AtomicBoolean(false)
        return try {
            val take = gen.generate(
                VideoGenerationRequest(
                    prompt = prompt,
                    durationSec = durationSec,
                    aspect = aspect,
                    resolution = resolution,
                    firstFramePath = rawFirstFrame,
                ),
            ) { stage ->
                if (stage == VideoJobStage.Submitted || stage == VideoJobStage.Queued || stage == VideoJobStage.Running) {
                    submitted.set(true)
                }
            }
            ToolExecution(
                content = ok {
                    put("model", gen.modelName)
                    put("path", take.path)
                    if (take.durationMs != null) put("durationMs", take.durationMs)
                    put("width", take.width)
                    put("height", take.height)
                    put("taskUsed", usedAfter)
                    put("taskLimit", state.allowance.limit)
                }.content,
                image = if (ctx.config.visionEnabled) take.poster else null,
            )
        } catch (c: CancellationException) {
            if (!submitted.get()) state.allowance.refund(1)
            throw c
        } catch (e: VideoModelError.Unconfirmed) {
            // Do NOT refund: the paid job may exist on the server.
            fail("video_submit_unconfirmed", "Could not confirm whether the video job was created. Do not retry automatically; it may have been billed.", false)
        } catch (e: VideoModelError.Timeout) {
            fail("video_timeout", "Video generation timed out after submission. Do not retry; the job may have been billed.", true)
        } catch (e: VideoModelError.Failed) {
            state.allowance.refund(1)
            fail("video_generation_failed", e.message ?: "Video generation failed on the service.", true)
        } catch (e: VideoModelError.Unsupported) {
            state.allowance.refund(1)
            fail("video_unsupported", e.message ?: "Video request is unsupported.", false)
        } catch (e: VideoModelError.BadResponse) {
            fail("video_bad_response", e.message ?: "Unreadable video response. Do not retry; it may have been billed.", true)
        } catch (e: ModelError) {
            if (MediaShared.isSurelyNotBilled(e)) state.allowance.refund(1)
            val (code, recoverable) = MediaShared.mapModelError("video", e)
            val note = if (e is ModelError.Server && e.status in 400..499) {
                return fail("video_request_rejected", e.message ?: "Video request rejected.", true)
            } else {
                e.message ?: "Video generation failed."
            }
            fail(code, note, recoverable)
        } catch (e: Exception) {
            // Unknown failure after reservation: do NOT refund blindly if already submitted.
            if (!submitted.get()) state.allowance.refund(1)
            fail("video_failed", e.message ?: "Video generation failed.", true)
        }
    }
}

internal object VideoGroup {
    val tools: List<AgentTool> = listOf(VideoFramesTool, VideoInfoTool, VideoSaveTool, VideoGenerateTool)
}
