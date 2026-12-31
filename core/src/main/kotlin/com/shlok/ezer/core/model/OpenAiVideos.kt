package com.shlok.ezer.core.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException

object OpenAiVideos : VideoBackend {
    override val id = "openai-videos"
    override val modelHint = "sora-2"
    override val models = listOf("sora-2", "sora-2-pro")

    
    internal val SECONDS = listOf(4, 8, 12)

    override fun serves(baseUrl: String): Boolean {
        val url = baseUrl.trim().toHttpUrlOrNull() ?: return false
        if (!url.isHttps) return false
        return url.host == "api.openai.com" && url.port == 443
    }

    override fun capabilities(model: String): VideoCapabilities = VideoCapabilities(
        durations = SECONDS.first()..SECONDS.last(),
        aspects = setOf("16:9", "9:16"),
        resolutions = if ("pro" in model.trim().lowercase()) setOf("720p", "1080p") else setOf("720p"),
        supportsFirstFrame = true,
        firstFrameKeepsAspect = false,
        supportsAudio = false,
    )

    
    internal fun seconds(requested: Int): Int = SECONDS.minByOrNull { kotlin.math.abs(it - requested) * 2 - (if (it > requested) 1 else 0) }!!

    
    internal fun size(aspect: String, resolution: String): String {
        val portrait = aspect == "9:16"
        return if (resolution == "1080p") (if (portrait) "1024x1792" else "1792x1024") else (if (portrait) "720x1280" else "1280x720")
    }

    override fun create(endpoint: VideoEndpoint): VideoModel = OpenAiVideosModel(
        endpoint.baseUrl, endpoint.apiKey, endpoint.model, capabilities(endpoint.model), endpoint.http, endpoint.headers,
        keySupplier = endpoint.nextKey, keyLedger = endpoint.keyLedger,
    )
}

class OpenAiVideosModel(
    baseUrl: String,
    private val apiKey: String,
    private val model: String,
    override val capabilities: VideoCapabilities,
    private val http: OkHttpClient,
    private val headers: Map<String, String> = emptyMap(),
    private val pollMs: Long = 5_000,
    private val timeoutMs: Long = 30 * 60_000,
    private val keySupplier: (() -> String?)? = null,
    
    private val keyLedger: KeyLedger? = null,
) : VideoModel {
    override val name: String get() = model
    private fun resolveKey(): String = keySupplier?.invoke()?.takeIf { it.isNotBlank() } ?: apiKey
    private val root = baseUrl.trimEnd('/')
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonType = "application/json".toMediaType()
    private val submitHttp = http.newBuilder().retryOnConnectionFailure(false).build()

    override suspend fun generate(request: VideoRequest, onProgress: suspend (VideoJobStage) -> Unit): VideoOutput {
        if (request.prompt.isBlank()) throw VideoModelError.Unsupported("prompt is empty")
        val seconds = OpenAiVideos.seconds(request.durationSec)
        val submitted = submit(request, seconds)
        val jobId = submitted.jobId
        // The job is paid for. Only the user's stop deletes it, never trouble with asking for its state.
        val done = try {
            onProgress(VideoJobStage.Submitted)
            withTimeoutOrNull(timeoutMs) { poll(jobId, submitted.key, onProgress) }
        } catch (e: CancellationException) {
            abandon(jobId, submitted.key); throw e
        } ?: throw VideoModelError.Timeout("video job did not finish within ${timeoutMs / 60_000} minutes")
        val durationMs = seconds * 1000L
        val link = done.url?.let { absolute(it) }
        if (link != null && link.host != root.toHttpUrlOrNull()?.host) return VideoOutput(url = link.toString(), jobId = jobId, durationMs = durationMs)
        return VideoOutput(bytes = download(link?.toString() ?: "$root/videos/$jobId/content", submitted.key), jobId = jobId, durationMs = durationMs)
    }

    
    private suspend fun submit(request: VideoRequest, seconds: Int): Submitted = withKeyRotationOnFailure(::resolveKey, keyLedger) { key ->
        val size = OpenAiVideos.size(request.aspect, request.resolution)
        val first = request.firstFrame
        val body = if (first == null) buildJsonObject {
            put("model", model)
            put("prompt", request.prompt)
            put("seconds", seconds.toString())
            put("size", size)
        }.toString().toRequestBody(jsonType) else {
            val mime = (request.firstFrameMime ?: "image/jpeg").lowercase()
            val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
            MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("model", model)
                .addFormDataPart("prompt", request.prompt)
                .addFormDataPart("seconds", seconds.toString())
                .addFormDataPart("size", size)
                .addFormDataPart("input_reference", "first_frame.$ext", first.toRequestBody(mime.toMediaType()))
                .build()
        }
        val req = Request.Builder().url("$root/videos").withHeaders(headers)
            .headerOrReject("Authorization", "Bearer ${key.orEmpty()}").post(body).build()
        val r = try {
            HttpSupport.execute(submitHttp, req)
        } catch (e: ModelError.Network) {
            val c = e.cause
            if (c is UnknownHostException || c is ConnectException || c is NoRouteToHostException) throw e
            throw VideoModelError.Unconfirmed(e)
        }
        if (r.status !in 200..299) throw ModelHttp.openAiError(r.status, r.retryAfter, r.body, model)
        val o = parse(r.body)
        Submitted(str(o, "id") ?: throw VideoModelError.BadResponse("no video id"), key.orEmpty())
    }

    
    private class Submitted(val jobId: String, val key: String)

    private class Done(val url: String?)

    private suspend fun poll(jobId: String, key: String, onProgress: suspend (VideoJobStage) -> Unit): Done {
        var last = VideoJobStage.Submitted
        var failures = 0
        var refusals = 0
        while (true) {
            delay(pause(failures))
            val o = try {
                val r = HttpSupport.execute(http, video(jobId, key).get().build())
                if (r.status !in 200..299) throw ModelHttp.openAiError(r.status, r.retryAfter, r.body, model)
                parse(r.body)
            } catch (e: ModelError) {
                failures++
                // One refusal can come from a gateway in between. Several mean that the key or the job is gone.
                if (!e.transient() && ++refusals >= MAX_REFUSALS) throw e
                continue
            } catch (_: VideoModelError.BadResponse) {
                failures++
                continue
            }
            failures = 0
            refusals = 0
            when (str(o, "status")?.lowercase()) {
                "completed", "succeeded", "success" -> return Done(str(o, "url") ?: str(o, "video_url")
                    ?: listOf("result", "content", "data", "output").firstNotNullOfOrNull { k ->
                        (o[k] as? JsonObject)?.let { str(it, "url") ?: str(it, "video_url") }
                    })
                "failed", "error" -> {
                    val err = o["error"] as? JsonObject
                    throw VideoModelError.Failed((err?.let { str(it, "message") } ?: "video task failed").take(300))
                }
                "cancelled", "canceled" -> throw VideoModelError.Failed("video task was cancelled")
                "expired" -> throw VideoModelError.Timeout("video task expired")
                "queued", "pending", "submitted" -> if (last != VideoJobStage.Queued && last != VideoJobStage.Running) {
                    last = VideoJobStage.Queued; onProgress(last)
                }
                else -> if (last != VideoJobStage.Running) { last = VideoJobStage.Running; onProgress(last) }
            }
        }
    }

    private fun pause(failures: Int): Long = (pollMs shl failures.coerceAtMost(10)).coerceAtMost(maxOf(pollMs, MAX_PAUSE_MS))

    private fun absolute(link: String): okhttp3.HttpUrl? {
        val base = root.toHttpUrlOrNull() ?: return link.toHttpUrlOrNull()
        return link.toHttpUrlOrNull() ?: base.resolve(link)
    }

    private suspend fun download(url: String, key: String): ByteArray {
        val req = Request.Builder().url(url).withHeaders(headers)
            .headerOrReject("Authorization", "Bearer $key").get().build()
        return try {
            HttpSupport.load(http, req) { resp ->
                if (!resp.isSuccessful) throw ModelError.Server(resp.code, resp.body?.string()?.take(200))
                val body = resp.body ?: throw VideoModelError.BadResponse("empty video content")
                val out = ByteArrayOutputStream()
                body.byteStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_VIDEO_BYTES) throw VideoModelError.BadResponse("video larger than ${MAX_VIDEO_BYTES / 1_000_000} MB")
                        out.write(buf, 0, n)
                    }
                }
                out.toByteArray()
            }
        } catch (e: IOException) {
            throw HttpSupport.networkError(http, req, e)
        }
    }

    private suspend fun abandon(jobId: String, key: String) {
        withContext(NonCancellable) {
            withTimeoutOrNull(5_000L) { runCatching { HttpSupport.execute(http, video(jobId, key).delete().build()) } }
        }
    }

    private fun video(jobId: String, key: String): Request.Builder = Request.Builder().url("$root/videos/$jobId")
        .withHeaders(headers).headerOrReject("Authorization", "Bearer $key")

    private fun parse(body: String): JsonObject =
        runCatching { json.parseToJsonElement(body).jsonObject }.getOrElse { throw VideoModelError.BadResponse("bad video response") }

    private fun str(o: JsonObject, key: String): String? = (o[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun ModelError.transient(): Boolean =
        this is ModelError.Network || this is ModelError.RateLimited || (this is ModelError.Server && status >= 500) ||
            (this is ModelError.Proxy && ModelErrors.transient(this))

    companion object {
        private const val MAX_REFUSALS = 5
        private const val MAX_PAUSE_MS = 60_000L
        private const val MAX_VIDEO_BYTES = 300_000_000L
    }
}
