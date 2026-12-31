package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.agent.model.FailoverPolicy
import com.shlok.ezer.core.model.ImageCapabilities
import com.shlok.ezer.core.model.ImageError
import com.shlok.ezer.core.model.ImageModel
import com.shlok.ezer.core.model.ImageRequest
import com.shlok.ezer.core.model.ImageResponse
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.VideoCapabilities
import com.shlok.ezer.core.model.VideoJobStage
import com.shlok.ezer.core.model.VideoModel
import com.shlok.ezer.core.model.VideoModelError
import com.shlok.ezer.core.model.VideoOutput
import com.shlok.ezer.core.model.VideoRequest
import kotlin.math.abs

/** [failed] gave up with [reason], but may have made and charged the pictures. Asking [next] may cost a second time. */
class SecondCharge(val failed: String, val next: String, val reason: Throwable)

/**
 * A picture model with others behind it. When the first one may have charged already, [mayPayAgain] asks the user before the next one gets
 * the order. Without it nobody is asked a second time.
 */
class ImageModelWithBackups(
    private val models: List<ImageModel>, private val switches: ModelSwitches? = null, private val mayPayAgain: (suspend (SecondCharge) -> Boolean)? = null,
) : ImageModel {
    init { require(models.isNotEmpty()) { "No picture model" } }

    @Volatile private var last = models.first()
    override val name: String get() = last.name
    override val capabilities: ImageCapabilities get() = models.first().capabilities

    override suspend fun generate(request: ImageRequest): ImageResponse {
        var failed = models.first().name
        val able = models.filterIndexed { at, model -> at == 0 || model.capabilities.fits(request) }
        return askingBackups(able, { it.name }, switches, { error, next -> movesOn(error) && (surelyNotMade(error) || mayPayAgain?.invoke(SecondCharge(failed, next.name, error)) == true) }) { model ->
            failed = model.name
            val count = if (model === models.first()) request.count else minOf(request.count, model.capabilities.maxCount)
            model.generate(request.copy(count = count)).also { last = model }
        }
    }

    private fun ImageCapabilities.fits(request: ImageRequest) =
        request.aspect in aspects && (request.references.isEmpty() || (supportsEdit && request.references.size <= maxReferences))

    private fun movesOn(error: Throwable): Boolean = when (error) {
        is ImageError.BadImage, is ModelError.BadResponse -> true
        is ImageError.NotFetched -> movesOn(error.reason)
        else -> FailoverPolicy.canFailover(error)
    }
}

/** Whether the service refused the order. After a lost answer or a broken server the pictures may exist and cost money. */
internal fun surelyNotMade(error: Throwable): Boolean = when (error) {
    is ImageError.Unsupported, is ModelError.Auth, is ModelError.IllegalHeader, is ModelError.QuotaExceeded, is ModelError.RateLimited, is ModelError.ContentRefused,
    is ModelError.ContextTooLong, is ModelError.ModelNotFound, is ModelError.ModelNotAvailable, is ModelError.ReasoningEffortRejected, is ModelError.Proxy -> true
    is ModelError.Server -> error.status in 400..499 || error.status == 503 || error.status == 529
    is ModelError.Network -> neverSent(error)
    else -> false
}

/** A video model with others behind it. They only get an order that the service before refused at the door. */
class VideoModelWithBackups(private val models: List<VideoModel>, private val switches: ModelSwitches? = null) : VideoModel {
    init { require(models.isNotEmpty()) { "No video model" } }

    @Volatile private var last = models.first()
    override val name: String get() = last.name
    override val capabilities: VideoCapabilities get() = models.first().capabilities

    override suspend fun generate(request: VideoRequest, onProgress: suspend (VideoJobStage) -> Unit): VideoOutput {
        var taken = false
        val able = models.mapIndexedNotNull { at, model -> if (at == 0) model to request else model.capabilities.closest(request)?.let { model to it } }
        return askingBackups(able, { it.first.name }, switches, { error, _ -> !taken && error !is VideoModelError && FailoverPolicy.canFailover(error) }) { (model, wish) ->
            model.generate(wish) { stage ->
                taken = true
                onProgress(stage)
            }.also { last = model }
        }
    }
}

/** The same wish with the nearest length and size that this model has. Null when it cannot do it: another shape is another video. */
internal fun VideoCapabilities.closest(request: VideoRequest): VideoRequest? {
    val frame = request.firstFrame != null
    if (frame && !supportsFirstFrame) return null
    if (request.aspect !in aspects && !(frame && firstFrameKeepsAspect)) return null
    val lines = lines(request.resolution)
    val resolution = if (request.resolution in resolutions) request.resolution else resolutions.minWithOrNull(compareBy({ abs(lines(it) - lines) }, { -lines(it) })) ?: return null
    return request.copy(durationSec = nearest(request.durationSec, durationsFor(resolution)) ?: return null, resolution = resolution)
}

private fun lines(resolution: String) = resolution.filter { it.isDigit() }.toIntOrNull() ?: 0

/** The longer one when two are equally near. */
internal fun nearest(wanted: Int, all: Collection<Int>): Int? = all.minWithOrNull(compareBy({ abs(it - wanted) }, { -it }))
