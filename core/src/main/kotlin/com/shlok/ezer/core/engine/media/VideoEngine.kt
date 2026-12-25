package com.shlok.ezer.core.engine.media

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.action.Risk as ApprovalRisk
import com.shlok.ezer.core.cap.video.VIDEO
import com.shlok.ezer.core.cap.video.VideoError
import com.shlok.ezer.core.cap.video.VideoGenerationPort
import com.shlok.ezer.core.cap.video.VideoGenerationRequest
import com.shlok.ezer.core.cap.video.VideoPort
import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.model.BackupStopped
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.VideoJobStage
import com.shlok.ezer.core.model.VideoModelError
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.ArgError
import com.shlok.ezer.core.tool.Args
import com.shlok.ezer.core.tool.Concurrency
import com.shlok.ezer.core.tool.Entry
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
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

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
    override val folds: Boolean = true
    private val allowance = MediaShared.TaskAllowance(maxPerTask.coerceAtLeast(0))

    override fun status(): CapabilityStatus = CapabilityStatus.Available

    override fun tools(): List<AgentTool> = VideoGroup.tools

    override fun sections(env: PromptEnv): List<String> =
        MediaShared.capabilitySections(id, tools().mapTo(mutableSetOf()) { it.name }, env)

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = VideoState(port, generation, allowance, defaultDuration, defaultAspect, defaultResolution)
    }

    companion object {
        val KEY = CapabilityKey<VideoState>("engine_video_state")
    }
}

private val videoFramesDef = ToolDef(
    name = "video_frames",
    description = Prompts.tool("video_frames"),
    props = linkedMapOf(
        "path" to str("Workspace video path, e.g. /workspace/inbox/clip.mp4."),
        "count" to int("How many frames to sample evenly, 1-12 (default 6).", min = 1, max = 12),
    ),
    required = listOf("path"),
)

private val videoInfoDef = ToolDef(
    name = "video_info",
    description = Prompts.tool("video_info"),
    props = linkedMapOf(
        "path" to str("Workspace video path, e.g. /workspace/inbox/clip.mp4."),
    ),
    required = listOf("path"),
)

private val videoSaveDef = ToolDef(
    name = "video_save",
    description = Prompts.tool("video_save"),
    props = linkedMapOf(
        "path" to str("Workspace video path, e.g. /workspace/out/video/clip.mp4."),
        "name" to str("Optional file name to save as, without a path."),
    ),
    required = listOf("path"),
)

private val videoGenerateDef = ToolDef(
    name = "video_generate",
    description = Prompts.tool("video_generate"),
    props = linkedMapOf(
        "prompt" to str("What the video should show, 1-4000 characters."),
        "durationSec" to int("Duration in seconds; the model's capability range applies.", min = 1, max = 60),
        "aspect" to str("Aspect ratio, e.g. 16:9 or 9:16.", enum = listOf("16:9", "9:16", "1:1", "4:3", "3:4", "21:9")),
        "resolution" to str("Resolution, e.g. 480p, 720p or 1080p.", enum = listOf("480p", "720p", "768p", "1080p", "4k")),
        "first_frame_path" to str("Optional workspace image path to use as the first frame."),
        "name" to str("Optional file name to suggest, without a path."),
    ),
    required = listOf("prompt"),
)

internal object VideoFramesTool : AgentTool {
    override val def = videoFramesDef
    override val verb = Verb.VideoFrames
    override val capability = VIDEO
    override val offScreen = true
    override val risk = Risk.Read
    override val entry: Entry = Entry.Opens
    override val concurrency: Concurrency = Concurrency.ParallelSafe
    override val label: String = "Look at video"

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        (o["path"] as? JsonPrimitive)?.contentOrNull

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[VideoCapability.KEY] ?: return fail("video_unavailable", "Video tools are unavailable.", false)
        val path = MediaShared.requireWorkspacePath(a.str("path", min = 1, max = 500)!!, "path")
        val count = a.int("count", 1, 12) ?: 6
        return try {
            val info = state.port.info(path)
            val frames = state.port.frames(path, count)
            if (frames.isEmpty()) return fail("video_bad_media", "no frames could be read from the video")
            val vision = ctx.config.visionEnabled
            ToolExecution(
                content = ok {
                    put("path", info.path)
                    if (info.durationMs != null) put("durationMs", info.durationMs)
                    put("width", info.width)
                    put("height", info.height)
                    put("hasAudio", info.hasAudio)
                    put("vision", vision)
                    if (!vision) {
                        put("note", "Frames were extracted, but the active model cannot view images.")
                    }
                    put(
                        "frames",
                        buildJsonArray {
                            for (f in frames) {
                                add(
                                    buildJsonObject {
                                        put("atMs", f.atMs)
                                        put("bytes", f.jpeg.size)
                                    },
                                )
                            }
                        },
                    )
                }.content,
                images = if (vision) frames.map { it.jpeg } else emptyList(),
            )
        } catch (c: CancellationException) {
            throw c
        } catch (e: VideoError.Unsupported) {
            fail("video_unsupported", e.message ?: "video format is not supported", false)
        } catch (e: VideoError.TooLarge) {
            fail("video_too_large", e.message ?: "video is too large", false)
        } catch (e: VideoError.BadVideo) {
            fail("video_bad_media", e.message ?: "could not read video")
        } catch (e: Exception) {
            fail("video_failed", e.message ?: "could not read video frames")
        }
    }
}

internal object VideoInfoTool : AgentTool {
    override val def = videoInfoDef
    override val verb = Verb.VideoInfo
    override val capability = VIDEO
    override val offScreen = true
    override val risk = Risk.Read
    override val concurrency: Concurrency = Concurrency.ParallelSafe
    override val label: String = "Video info"

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        (o["path"] as? JsonPrimitive)?.contentOrNull

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[VideoCapability.KEY] ?: return fail("video_unavailable", "Video tools are unavailable.", false)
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
            fail("video_unsupported", e.message ?: "video format is not supported", false)
        } catch (e: VideoError.TooLarge) {
            fail("video_too_large", e.message ?: "video is too large", false)
        } catch (e: VideoError.BadVideo) {
            fail("video_bad_media", e.message ?: "could not read video")
        } catch (e: Exception) {
            fail("video_failed", e.message ?: "could not read video info")
        }
    }
}

internal object VideoSaveTool : AgentTool {
    override val def = videoSaveDef
    override val verb = Verb.VideoSave
    override val capability = VIDEO
    override val offScreen = true
    override val risk = Risk.Write
    override val approvalRisk: ApprovalRisk = ApprovalRisk(ActionRisk.Change)
    override val logged: Boolean = true
    override val label: String = "Save video"

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        (o["path"] as? JsonPrimitive)?.contentOrNull

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[VideoCapability.KEY] ?: return fail("video_unavailable", "Video tools are unavailable.", false)
        val path = MediaShared.requireWorkspacePath(a.str("path", min = 1, max = 500)!!, "path")
        val name = MediaShared.optionalName(a.o, "name")
        return try {
            val saved = state.port.saveToMovies(path, name)
            ok {
                put("path", path)
                put("savedAs", saved.savedAs)
                put("uri", saved.uri)
                put("bytes", saved.bytes)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: VideoError.Unsupported) {
            fail("video_unsupported", e.message ?: "video format is not supported", false)
        } catch (e: VideoError.TooLarge) {
            fail("video_too_large", e.message ?: "video is too large", false)
        } catch (e: VideoError.BadVideo) {
            fail("video_bad_media", e.message ?: "could not read video")
        } catch (e: Exception) {
            fail("video_failed", e.message ?: "could not save video")
        }
    }
}

internal object VideoGenerateTool : AgentTool {
    override val def = videoGenerateDef
    override val verb = Verb.VideoGenerate
    override val capability = VIDEO
    override val offScreen = true
    override val risk = Risk.Write
    override val logged: Boolean = true
    override val wideTarget: Boolean = true
    override val entry: Entry = Entry.Opens
    override val label: String = "Generate video"

    override fun available(ctx: ToolContext): Boolean = ctx[VideoCapability.KEY]?.generation != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[VideoCapability.KEY] ?: return fail("video_unavailable", "Video tools are unavailable.", false)
        val gen = state.generation ?: return fail("video_unavailable", "No video generation model is configured. Ask the user to pick one in Settings > Models.", false)
        val caps = gen.capabilities

        // Keep pre-pay validation checks before reserving allowance.
        val prompt = a.str("prompt", min = 1, max = 4000)!!
        MediaShared.optionalName(a.o, "name")
        val rawFirstFrame = a.o["first_frame_path"]?.let { el ->
            if (el is JsonNull) null
            else {
                val p = el as? JsonPrimitive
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
                images = if (ctx.config.visionEnabled && take.poster != null) listOf(take.poster) else emptyList(),
            )
        } catch (c: CancellationException) {
            if (!submitted.get()) state.allowance.refund(1)
            throw c
        } catch (e: BackupStopped) {
            if (!submitted.get()) state.allowance.refund(1)
            fail("video_stopped_by_user", e.message ?: "the user stopped the backup model", false)
        } catch (e: VideoModelError.Unconfirmed) {
            // Never refund Unconfirmed, even before Submitted.
            fail("video_submit_unconfirmed", "Could not confirm whether the video job was created. Do not retry automatically; it may have been billed.", false)
        } catch (e: VideoModelError.Failed) {
            state.allowance.refund(1)
            fail("video_generation_failed", e.message ?: "Video generation failed.", true)
        } catch (e: VideoModelError.Timeout) {
            if (!submitted.get()) state.allowance.refund(1)
            fail("video_timeout", "Video generation timed out. Do not retry; the job may have been billed.", true)
        } catch (e: VideoModelError.Unsupported) {
            if (!submitted.get()) state.allowance.refund(1)
            fail("video_unsupported", e.message ?: "Video request is unsupported.", false)
        } catch (e: VideoModelError.BadResponse) {
            if (!submitted.get()) state.allowance.refund(1)
            fail("video_bad_response", e.message ?: "Unreadable video response. Do not retry; it may have been billed.", true)
        } catch (e: ModelError) {
            if (!submitted.get()) state.allowance.refund(1)
            if (e is ModelError.Server && e.status in 400..499) {
                return fail("video_request_rejected", e.message ?: "Video request rejected.", true)
            }
            val (code, recoverable) = MediaShared.mapModelError("video", e)
            fail(code, e.message ?: "Video generation failed.", recoverable)
        } catch (e: Exception) {
            // Repair point 10: before Submitted refund every error except Unconfirmed; after Submitted only Failed.
            if (!submitted.get()) state.allowance.refund(1)
            fail("video_failed", e.message ?: "Video generation failed.", true)
        }
    }
}

internal object VideoGroup {
    val tools: List<AgentTool> = listOf(VideoFramesTool, VideoInfoTool, VideoSaveTool, VideoGenerateTool)
}
