package com.shlok.ezer.core.model

import com.shlok.ezer.core.engine.agent.model.FailoverPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.supervisorScope

/** [failed] did not work and [next] is trying the same job now. */
class ModelSwitch(val failed: String, val next: String, val error: Throwable) {
    internal val stopped = CompletableDeferred<Unit>()

    /** Ends the job instead of waiting for the backup model. */
    fun stop() {
        stopped.complete(Unit)
    }
}

/** The user stopped a backup model. [reason] is why [failed], the model before it, did not work. */
class BackupStopped(val reason: Throwable, val failed: String) : Exception("the user stopped the backup model", reason)

/** The jobs of one task that run on a backup model right now, for the screen to show. */
class ModelSwitches(private val onChange: (List<ModelSwitch>) -> Unit = {}) {
    private val _now = MutableStateFlow<List<ModelSwitch>>(emptyList())
    val now: StateFlow<List<ModelSwitch>> = _now.asStateFlow()

    internal suspend fun <T> during(switch: ModelSwitch, block: suspend () -> T): T {
        change { it + switch }
        try {
            return supervisorScope {
                val work = async { block() }
                select {
                    switch.stopped.onAwait {
                        work.cancel()
                        throw BackupStopped(switch.error, switch.failed)
                    }
                    work.onAwait { it }
                }
            }
        } finally {
            change { it - switch }
        }
    }

    @Synchronized private fun change(next: (List<ModelSwitch>) -> List<ModelSwitch>) {
        _now.value = next(_now.value)
        onChange(_now.value)
    }
}

/** Runs one job on the first of [models] and moves on to the next one when [mayMoveOn] allows it for the error. */
suspend fun <M, T> withBackups(
    models: List<M>,
    name: (M) -> String,
    switches: ModelSwitches?,
    mayMoveOn: (Throwable) -> Boolean = FailoverPolicy::canFailover,
    run: suspend (M) -> T,
): T {
    var failed: M? = null
    var error: Throwable? = null
    models.forEachIndexed { i, model ->
        val before = error
        try {
            return if (before == null || switches == null) run(model)
            else switches.during(ModelSwitch(name(failed ?: model), name(model), before)) { run(model) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Whoever pays needs to know about every attempt, not only about the last one.
            if (before != null && before !== e && e !is BackupStopped) e.addSuppressed(before)
            if (e is BackupStopped || i == models.lastIndex || !mayMoveOn(e)) throw e
            failed = model
            error = e
        }
    }
    throw IllegalArgumentException("no model to run on")
}

/** An image model with backups. A backup that cannot make the requested picture is left out. */
class ImageModelWithBackups(
    private val models: List<ImageModel>,
    private val switches: ModelSwitches? = null,
) : ImageModel {
    @Volatile private var last = models.first()

    /** The model that made the newest picture. */
    override val name: String get() = last.name
    override val capabilities: ImageCapabilities get() = models.first().capabilities

    override suspend fun generate(request: ImageRequest): ImageResponse {
        val able = models.take(1) + models.drop(1).filter { it.capabilities.canMake(request) }
        return withBackups(able, { it.name }, switches, { it is ImageError.BadImage || it is ModelError.BadResponse || FailoverPolicy.canFailover((it as? ImageError.NotFetched)?.reason ?: it) }) { model ->
            val response = model.generate(request.copy(count = request.count.coerceAtMost(model.capabilities.maxCount)))
            if (response.images.isEmpty()) throw ModelError.BadResponse("the image service returned no image")
            last = model
            response
        }
    }

    private fun ImageCapabilities.canMake(request: ImageRequest): Boolean =
        request.aspect in aspects && (request.references.isEmpty() || supportsEdit && request.references.size <= maxReferences)
}

/**
 * A video model with backups. Once a service took the job it may cost money, so nothing is asked twice after that:
 * a backup only runs when the service before it refused the request at the door.
 */
class VideoModelWithBackups(
    private val models: List<VideoModel>,
    private val switches: ModelSwitches? = null,
) : VideoModel {
    @Volatile private var last = models.first()
    override val name: String get() = last.name
    override val capabilities: VideoCapabilities get() = models.first().capabilities

    override suspend fun generate(request: VideoRequest, onProgress: suspend (VideoJobStage) -> Unit): VideoOutput {
        val able = models.mapIndexedNotNull { i, m -> if (i == 0) m to request else m.capabilities.fit(request)?.let { m to it } }
        var taken = false
        return withBackups(able, { it.first.name }, switches, { !taken && FailoverPolicy.canFailover(it) }) { (model, fitted) ->
            last = model
            model.generate(fitted) { stage ->
                taken = true
                onProgress(stage)
            }
        }
    }

    /** The request with the nearest length and size this model offers, or null when it would be another video. */
    private fun VideoCapabilities.fit(request: VideoRequest): VideoRequest? {
        if (request.aspect !in aspects || request.firstFrame != null && !supportsFirstFrame) return null
        val size = request.resolution.takeIf { it in resolutions } ?: resolutions.minByOrNull { kotlin.math.abs(lines(it) - lines(request.resolution)) } ?: return null
        val length = durationsFor(size).minByOrNull { kotlin.math.abs(it - request.durationSec) } ?: return null
        return request.copy(resolution = size, durationSec = length)
    }

    private fun lines(resolution: String): Int = if (resolution == "4k") 2160 else resolution.removeSuffix("p").toIntOrNull() ?: 720
}
