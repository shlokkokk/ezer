package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.scalar
import com.shlok.ezer.core.engine.net.str
import com.shlok.ezer.core.model.VideoJobStage
import com.shlok.ezer.core.model.VideoRequest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Base64

private const val PNG = "image/png"

private fun VideoRequest.frameBase64(): String? = firstFrame?.let { Base64.getEncoder().encodeToString(it) }
private fun VideoRequest.frameUrl(): String? = frameBase64()?.let { "data:${firstFrameMime ?: PNG};base64,$it" }

/** Every service has its paths at the root of its host. */
private fun HttpUrl.at(path: String, vararg more: String): HttpUrl.Builder =
    newBuilder().encodedPath(path).query(null).fragment(null).apply { more.forEach(::addPathSegment) }

private fun reason(vararg texts: String?): String = takeFirst(texts) ?: "the service gave no reason"
private fun takeFirst(texts: Array<out String?>) = texts.firstOrNull { !it.isNullOrBlank() }?.let { ErrorText.of(it).detail.ifEmpty { it.takeWhole(300) } }

/** Words for the same thing in all services. */
private fun stage(state: String): VideoJobStage? = when (state) {
    "pending", "queued", "queueing", "inqueue", "submitted", "preparing" -> VideoJobStage.Queued
    "running", "processing", "in_progress", "inprogress" -> VideoJobStage.Running
    else -> null
}

internal class OpenAiVideo(private val host: HttpUrl, private val model: String) : VideoService {
    override fun seconds(request: VideoRequest): Int = nearest(request.durationSec, LENGTHS)!!

    override fun order(request: VideoRequest): MediaLine.Ask {
        val fields = linkedMapOf("model" to model, "prompt" to request.prompt, "seconds" to seconds(request).toString(), "size" to size(request))
        val frame = request.firstFrame
        val body = if (frame == null) MediaLine.body(buildJsonObject { fields.forEach { (name, value) -> put(name, value) } }) else {
            val mime = request.firstFrameMime ?: PNG
            MultipartBody.Builder().setType(MultipartBody.FORM).apply { fields.forEach { (name, value) -> addFormDataPart(name, value) } }
                .addFormDataPart("input_reference", "first_frame.${mime.substringAfter('/')}", frame.toRequestBody(mime.toMediaTypeOrNull())).build()
        }
        return MediaLine.Ask(host.at("/v1/videos").build(), body)
    }

    private fun size(request: VideoRequest): String {
        val (long, short) = if (request.resolution == "1080p") 1792 to 1024 else 1280 to 720
        return if (request.aspect == "9:16") "${short}x$long" else "${long}x$short"
    }

    override fun jobId(root: JsonObject): String? = root.str("id")
    override fun question(id: String) = MediaLine.Ask(host.at("/v1/videos", id).build())
    override fun cancel(id: String) = MediaLine.Ask(host.at("/v1/videos", id).build(), method = "DELETE")

    override fun state(id: String, root: JsonObject): JobState? = when (val state = root.str("status")?.lowercase()) {
        null -> null
        "completed" -> JobState.Content(MediaLine.Ask(host.at("/v1/videos", id, "content").build()))
        "failed", "cancelled", "canceled", "expired" -> {
            val error = root.obj("error")
            if (error?.str("code") in REFUSED) JobState.Refused() else JobState.Failed(reason(error?.str("message"), error?.str("code")))
        }
        else -> JobState.Waiting(stage(state))
    }

    private companion object {
        val LENGTHS = listOf(4, 8, 12)
        val REFUSED = setOf("moderation_blocked", "content_policy_violation")
    }
}

internal class WanVideo(private val host: HttpUrl, private val model: String) : VideoService {
    private val errors = VendorErrors.DashScope(model)
    private fun none(root: JsonObject): JobState? = null.also { errors.check(root) }

    override fun order(request: VideoRequest) = MediaLine.Ask(host.at("/api/v1/services/aigc/video-generation/video-synthesis").build(), MediaLine.body(buildJsonObject {
        put("model", model)
        putJsonObject("input") {
            put("prompt", request.prompt)
            request.frameUrl()?.let { frame -> putJsonArray("media") { addJsonObject { put("type", "first_frame"); put("url", frame) } } }
        }
        putJsonObject("parameters") {
            put("resolution", request.resolution.uppercase())
            put("duration", request.durationSec)
            // A video that starts with a picture gets the shape of it.
            if (!model.endsWith("i2v")) put("ratio", request.aspect)
            put("watermark", false)
        }
    }), extra = mapOf("X-DashScope-Async" to "enable"))

    override fun jobId(root: JsonObject): String? {
        errors.check(root)
        return root.obj("output")?.str("task_id")
    }

    override fun question(id: String) = MediaLine.Ask(host.at("/api/v1/tasks", id).build())

    /** Only works while the job waits. */
    override fun cancel(id: String) = MediaLine.Ask(host.at("/api/v1/tasks", id, "cancel").build(), ByteArray(0).toRequestBody())

    override fun state(id: String, root: JsonObject): JobState? {
        val output = root.obj("output") ?: return none(root)
        return when (val state = output.str("task_status")?.lowercase()) {
            null -> none(root)
            "succeeded" -> output.str("video_url")?.let(JobState::Link)
            "failed", "canceled", "unknown" -> if (output.str("code") == "DataInspectionFailed") JobState.Refused() else JobState.Failed(reason(output.str("message"), output.str("code"), "the job is $state"))
            else -> JobState.Waiting(stage(state))
        }
    }
}

internal class HailuoVideo(private val host: HttpUrl, private val model: String) : VideoService {
    private val errors = VendorErrors.MiniMax(model)
    private fun none(root: JsonObject): JobState? = null.also { errors.check(root) }

    override fun order(request: VideoRequest) = MediaLine.Ask(host.at("/v1/video_generation").build(), MediaLine.body(buildJsonObject {
        put("model", model); put("prompt", request.prompt); put("duration", request.durationSec); put("resolution", request.resolution.uppercase())
        request.frameUrl()?.let { put("first_frame_image", it) }
    }))

    override fun jobId(root: JsonObject): String? {
        errors.check(root)
        return root.scalar("task_id")?.ifEmpty { null }
    }

    override fun question(id: String) = MediaLine.Ask(host.at("/v1/query/video_generation").addQueryParameter("task_id", id).build())

    override fun state(id: String, root: JsonObject): JobState? = when (val state = root.str("status")?.lowercase()) {
        null, "" -> none(root)
        "success" -> root.scalar("file_id")?.ifEmpty { null }?.let { file ->
            JobState.AskLink(MediaLine.Ask(host.at("/v1/files/retrieve").addQueryParameter("file_id", file).build())) { it.obj("file")?.str("download_url") }
        }
        "fail", "failed" -> {
            val answer = root.obj("base_resp")
            if (answer?.count("status_code") in REFUSED) JobState.Refused() else JobState.Failed(reason(answer?.str("status_msg")?.takeUnless { it == "success" }))
        }
        else -> JobState.Waiting(stage(state))
    }

    private companion object {
        val REFUSED = setOf(1026, 1027)
    }
}

internal class CogVideo(private val host: HttpUrl, private val model: String) : VideoService {
    private val errors = VendorErrors.Plain(model)
    private fun none(root: JsonObject): JobState? = null.also { errors.check(root) }

    override fun order(request: VideoRequest) = MediaLine.Ask(host.at("/api/paas/v4/videos/generations").build(), MediaLine.body(buildJsonObject {
        put("model", model); put("prompt", request.prompt); put("size", size(request))
        if (model == "cogvideox-3") { put("duration", request.durationSec); put("with_audio", true) }
        request.frameUrl()?.let { put("image_url", it) }
    }))

    private fun size(request: VideoRequest): String {
        val big = request.resolution == "1080p"
        return when (request.aspect) {
            "16:9" -> if (big) "1920x1080" else "1280x720"
            "9:16" -> if (big) "1080x1920" else "720x1280"
            else -> if (big) "1024x1024" else "960x960"
        }
    }

    override fun jobId(root: JsonObject): String? {
        errors.check(root)
        return root.str("id")
    }

    override fun question(id: String) = MediaLine.Ask(host.at("/api/paas/v4/async-result", id).build())

    override fun state(id: String, root: JsonObject): JobState? = when (val state = root.str("task_status")?.lowercase()) {
        null -> none(root)
        "success" -> root.objects("video_result").firstNotNullOfOrNull { it.str("url") }?.let(JobState::Link)
        "fail", "failed" -> JobState.Failed(reason(root.obj("error")?.str("message"), root.str("message")))
        else -> JobState.Waiting(stage(state))
    }
}

internal class SiliconFlowVideo(private val host: HttpUrl, private val model: String) : VideoService {
    private val errors = VendorErrors.Plain(model)
    private fun none(root: JsonObject): JobState? = null.also { errors.check(root) }

    override fun order(request: VideoRequest) = MediaLine.Ask(host.at("/v1/video/submit").build(), MediaLine.body(buildJsonObject {
        put("model", model); put("prompt", request.prompt)
        put("image_size", when (request.aspect) { "16:9" -> "1280x720"; "9:16" -> "720x1280"; else -> "960x960" })
        request.frameUrl()?.let { put("image", it) }
    }))

    override fun jobId(root: JsonObject): String? {
        errors.check(root)
        return root.str("requestId")
    }

    // A question that is sent as POST, but costs nothing.
    override fun question(id: String) = MediaLine.Ask(host.at("/v1/video/status").build(), MediaLine.body(buildJsonObject { put("requestId", id) }))

    override fun state(id: String, root: JsonObject): JobState? = when (val state = root.str("status")?.lowercase()) {
        null -> none(root)
        "succeed" -> root.obj("results")?.objects("videos")?.firstNotNullOfOrNull { it.str("url") }?.let(JobState::Link)
        "failed" -> JobState.Failed(reason(root.str("reason")))
        else -> JobState.Waiting(stage(state))
    }
}

internal class KlingVideo(private val host: HttpUrl, private val model: String) : VideoService {
    private val errors = VendorErrors.Kling(model)
    private fun none(root: JsonObject): JobState? = null.also { errors.check(root) }

    override fun order(request: VideoRequest): MediaLine.Ask {
        val frame = request.frameBase64()
        return MediaLine.Ask(host.at(if (frame == null) "/text-to-video" else "/image-to-video", model).build(), MediaLine.body(buildJsonObject {
            if (frame == null) put("prompt", request.prompt) else putJsonArray("contents") {
                addJsonObject { put("type", "prompt"); put("text", request.prompt) }
                addJsonObject { put("type", "first_frame"); put("url", frame) }
            }
            putJsonObject("settings") {
                put("resolution", request.resolution); put("duration", request.durationSec)
                if (frame == null) put("aspect_ratio", request.aspect)
            }
            putJsonObject("options") { putJsonObject("watermark_info") { put("enabled", false) } }
        }))
    }

    override fun jobId(root: JsonObject): String? {
        errors.check(root)
        return root.obj("data")?.str("id")
    }

    override fun question(id: String) = MediaLine.Ask(host.at("/tasks").addQueryParameter("task_ids", id).build())

    override fun state(id: String, root: JsonObject): JobState? {
        val job = root.objects("data").firstOrNull { it.str("id") == id } ?: root.obj("data") ?: return none(root)
        return when (val state = job.str("status")?.lowercase()) {
            null -> none(root)
            "succeeded", "succeed" -> job.objects("outputs").firstNotNullOfOrNull { it.str("url") }?.let(JobState::Link)
            "failed" -> JobState.Failed(reason(job.str("message")))
            else -> JobState.Waiting(stage(state))
        }
    }
}
