package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.VideoCapabilities
import com.shlok.ezer.core.model.VideoEndpoint
import com.shlok.ezer.core.model.VideoJobStage
import com.shlok.ezer.core.model.VideoModel
import com.shlok.ezer.core.model.VideoModelError
import com.shlok.ezer.core.model.VideoOutput
import com.shlok.ezer.core.model.VideoRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.Response

/** What a service says about its job. */
internal sealed interface JobState {
    class Waiting(val stage: VideoJobStage?) : JobState
    class Failed(val reason: String) : JobState
    class Refused : JobState
    class Link(val url: String) : JobState

    /** The video is made, but its link has to be asked for. */
    class AskLink(val ask: MediaLine.Ask, val read: (JsonObject) -> String?) : JobState

    /** The service itself gives the file, with the key. */
    class Content(val ask: MediaLine.Ask) : JobState
}

/** What is special about one service. */
internal interface VideoService {
    fun order(request: VideoRequest): MediaLine.Ask

    /** Null when there is none. Throws the refusal that stands in an answer with a good status. */
    fun jobId(root: JsonObject): String?
    fun question(id: String): MediaLine.Ask

    /** Null when the answer says nothing about the job. */
    fun state(id: String, root: JsonObject): JobState?

    /** Ends a job that nobody wants any more. Null when the service cannot do it. */
    fun cancel(id: String): MediaLine.Ask? = null

    /** The length the video will really have. */
    fun seconds(request: VideoRequest): Int = request.durationSec
}

/**
 * Orders a video and waits for it. The order goes out once and may cost money, so nothing after it gives the job up lightly: questions that
 * fail are asked again until the time is over, and so is the loading.
 */
internal class VideoJobModel(
    endpoint: VideoEndpoint, override val capabilities: VideoCapabilities, private val service: VideoService, private val pollMs: Long,
    private val timeoutMs: Long = 30 * 60_000, private val outside: Outside = Outside(),
) : VideoModel {
    override val name: String = endpoint.model
    private val keys = Keys(endpoint.apiKey, endpoint.nextKey, endpoint.keyLedger)
    private val line = MediaLine(endpoint.http, endpoint.headers, ServiceErrors(endpoint.model), outside)

    override suspend fun generate(request: VideoRequest, onProgress: suspend (VideoJobStage) -> Unit): VideoOutput {
        check(request)
        val job = order(request)
        try {
            onProgress(VideoJobStage.Submitted)
            return finish(job, wait(job, onProgress), service.seconds(request) * 1_000L)
        } catch (e: CancellationException) {
            withContext(NonCancellable) { cancel(job) }
            throw e
        }
    }

    /** All questions about a job need the key that ordered it. */
    private class Job(val id: String, val key: String?)

    private fun check(request: VideoRequest) {
        val can = capabilities
        when {
            request.firstFrame != null && !can.supportsFirstFrame -> refuse("this model does not support a first frame")
            request.resolution !in can.resolutions -> refuse("resolution ${request.resolution} is not supported")
            service.seconds(request) !in can.durationsFor(request.resolution) -> refuse("duration ${request.durationSec}s is not supported at ${request.resolution}")
            request.aspect !in can.aspects && !(request.firstFrame != null && can.firstFrameKeepsAspect) -> refuse("aspect ${request.aspect} is not supported")
        }
    }

    private fun refuse(why: String): Nothing = throw VideoModelError.Unsupported(why)

    private suspend fun order(request: VideoRequest): Job {
        val ask = service.order(request)
        return changingKeys(keys.inOrder(), keys.ledger, mayRetry = { true }) { key ->
            val named = try { line.root(ask, key)?.let(service::jobId) } catch (e: ModelError) { throw if (mayBeTaken(e)) VideoModelError.Unconfirmed(e) else e }
            val id = named ?: throw VideoModelError.Unconfirmed(ModelError.BadResponse("The service took the order but named no job"))
            if (!key.isNullOrEmpty()) keys.ledger?.accepted(key)
            Job(id, key)
        }
    }

    /** The line broke or the server fell over, so nobody knows whether the job exists. */
    private fun mayBeTaken(e: ModelError) = (e is ModelError.Network && !neverSent(e)) || (e is ModelError.Server && e.status >= 500 && e.status !in FULL) || e is ModelError.BadResponse

    private suspend fun wait(job: Job, onProgress: suspend (VideoJobStage) -> Unit): JobState {
        val begin = outside.elapsedMs()
        val question = service.question(job.id)
        var pause = pollMs
        var refusals = 0
        var shown = VideoJobStage.Submitted
        while (true) {
            delay(pause)
            val state = try {
                line.root(question, job.key)?.let { service.state(job.id, it) }.also { refusals = 0 }
            } catch (e: ModelError) {
                // The service knows the job, but not at once everywhere. Only a lasting no counts.
                if (!passes(e) && ++refusals >= MAX_REFUSALS) throw e
                null
            }
            pause = if (state == null) minOf(pause * 2, MAX_PAUSE_MS) else pollMs
            when (state) {
                null -> Unit
                is JobState.Failed -> throw VideoModelError.Failed(state.reason)
                is JobState.Refused -> throw ModelError.ContentRefused()
                is JobState.Waiting -> state.stage?.takeIf { it != shown }?.let {
                    shown = it
                    onProgress(it)
                }
                else -> return state
            }
            if (outside.elapsedMs() - begin >= timeoutMs) throw VideoModelError.Timeout("The video was not ready after ${timeoutMs / 60_000} minutes. Its job at the service is ${job.id}.")
        }
    }

    private fun passes(e: ModelError) = e is ModelError.Network || e is ModelError.Proxy || e is ModelError.RateLimited || e is ModelError.BadResponse || (e is ModelError.Server && e.status >= 500)

    private suspend fun finish(job: Job, made: JobState, durationMs: Long): VideoOutput {
        fun lost(why: String?): Nothing = throw VideoModelError.BadResponse("The video was made but could not be loaded: $why. Its job at the service is ${job.id}.")
        return try {
            when (made) {
                is JobState.Link -> VideoOutput(url = made.url, jobId = job.id, durationMs = durationMs)
                is JobState.AskLink -> VideoOutput(url = link(made, job.key) ?: lost("the service gave no link"), jobId = job.id, durationMs = durationMs)
                is JobState.Content -> VideoOutput(bytes = content(made.ask, job.key), jobId = job.id, durationMs = durationMs)
                else -> error("Not finished")
            }
        } catch (e: ModelError) {
            lost(e.message)
        } catch (e: TooManyBytes) {
            lost("it is larger than ${VideoFile.MAX_BYTES / 1_000_000} MB")
        }
    }

    private suspend fun link(made: JobState.AskLink, key: String?): String? {
        repeat(LINK_TRIES) { at ->
            try {
                line.root(made.ask, key)?.let(made.read)?.let { return it }
            } catch (e: ModelError) {
                if (at == LINK_TRIES - 1) throw e
            }
            delay(minOf(pollMs shl at, MAX_PAUSE_MS))
        }
        return null
    }

    private suspend fun content(ask: MediaLine.Ask, key: String?): ByteArray {
        val place = MemoryPlace()
        loadWhole(place, VideoFile.MAX_BYTES) { extra, read -> line.send(MediaLine.Ask(ask.url, extra = extra, timeoutSec = VideoFile.LOAD_SEC), key) { response: Response, _ -> read(response) } }
        return place.bytes.readByteArray()
    }

    private suspend fun cancel(job: Job) {
        val ask = service.cancel(job.id) ?: return
        // The user is waiting. What the service says to it changes nothing.
        try { line.send(MediaLine.Ask(ask.url, ask.body, ask.extra, timeoutSec = CANCEL_SEC, method = ask.method), job.key) { _, _ -> } } catch (e: ModelError) { }
    }

    private companion object {
        /** The service is full and took nothing. */
        val FULL = setOf(503, 529)
        const val MAX_REFUSALS = 6
        const val MAX_PAUSE_MS = 60_000L
        const val LINK_TRIES = 8
        const val CANCEL_SEC = 5
    }
}
