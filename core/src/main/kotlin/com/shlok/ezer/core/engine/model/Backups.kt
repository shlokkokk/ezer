package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.agent.model.FailoverPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** A backup is working now: [failed] gave up with [error], [next] took over. */
class ModelSwitch(val failed: String, val next: String, val error: Throwable) {
    @Volatile internal var job: Job? = null
    @Volatile internal var stopped = false
        private set

    /** Ends this job only. The caller of the model gets [BackupStopped]. */
    fun stop() {
        stopped = true
        job?.cancel()
    }
}

/** The user did not want the backup. [reason] is why the first model failed. */
class BackupStopped(val reason: Throwable, val failed: String) : Exception("the user stopped the backup model", reason)

/** All backups that work right now. [onChange] gets each new list in the right order. */
class ModelSwitches(private val onChange: (List<ModelSwitch>) -> Unit = {}) {
    private val working = MutableStateFlow<List<ModelSwitch>>(emptyList())
    val now: StateFlow<List<ModelSwitch>> = working.asStateFlow()

    internal fun add(switch: ModelSwitch) = change { it + switch }
    internal fun remove(switch: ModelSwitch) = change { it - switch }

    private fun change(edit: (List<ModelSwitch>) -> List<ModelSwitch>) = synchronized(this) {
        working.value = edit(working.value)
        onChange(working.value)
    }
}

/**
 * Asks [models] in order until one answers. [mayMoveOn] decides after an error whether the next one is asked. The error in the end carries
 * the earlier ones as suppressed, so that everybody who was asked can be found.
 */
suspend fun <M, T> withBackups(
    models: List<M>, name: (M) -> String, switches: ModelSwitches?, mayMoveOn: (Throwable) -> Boolean = FailoverPolicy::canFailover, run: suspend (M) -> T,
): T = askingBackups(models, name, switches, { error, _ -> mayMoveOn(error) }, run)

/** The same when [mayMoveOn] has to ask somebody. It gets the error and the model that would be next. */
internal suspend fun <M, T> askingBackups(models: List<M>, name: (M) -> String, switches: ModelSwitches?, mayMoveOn: suspend (Throwable, M) -> Boolean, run: suspend (M) -> T): T {
    require(models.isNotEmpty()) { "No model to ask" }
    var before: Exception? = null
    for ((index, model) in models.withIndex()) {
        val error = before
        try {
            if (error == null) return run(model)
            return ModelSwitch(name(models[index - 1]), name(model), error).carry(switches) { run(model) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: BackupStopped) {
            throw e
        } catch (e: Exception) {
            if (error != null && error !== e) e.addSuppressed(error)
            if (index == models.lastIndex || !mayMoveOn(e, models[index + 1])) throw e
            before = e
        }
    }
    throw IllegalStateException("Not reached")
}

private suspend fun <T> ModelSwitch.carry(switches: ModelSwitches?, run: suspend () -> T): T {
    val caller = currentCoroutineContext()
    caller.ensureActive()
    val own = Job(caller[Job]).also { job = it }
    try {
        switches?.add(this)
        // The result leaves as a value: an exception would be copied on its way out and lose what it carries.
        return withContext(own) { runCatching { run() } }.getOrThrow()
    } catch (e: CancellationException) {
        caller.ensureActive()
        throw if (stopped) BackupStopped(error, failed) else e
    } finally {
        own.cancel()
        switches?.remove(this)
    }
}
