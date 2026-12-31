package com.shlok.ezer.settings.ui.language

import kotlinx.coroutines.delay
import com.shlok.ezer.core.model.ModelError
import android.os.SystemClock
import android.content.Context
import com.shlok.ezer.contracts.AppScopeOwner
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.engine.model.ModelSession
import com.shlok.ezer.core.translate.LanguagePack
import com.shlok.ezer.core.translate.Translator
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.i18n.LanguagePacks
import com.shlok.ezer.task.TaskEnvironment
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/** The one translation that runs, or ran last. */
data class TranslationState(val tag: String, val done: Int, val total: Int, val stage: Stage, val refused: Int = 0, val problem: String? = null, /** The service takes no more requests this minute. */ val waiting: Boolean = false) {
    enum class Stage { Running, Stopped, Failed, NoModel, Finished }

    val running: Boolean get() = stage == Stage.Running
}

/**
 * Translates the app into a language with the user's own model. Every batch is saved, so stopping, an error or the end of the
 * process loses at most the requests under way. [marker] names the language while one is running; [resume] goes on with it when
 * the app starts again, because the user agreed to the whole translation.
 */
class TranslationWork(
    private val packs: LanguagePacks,
    private val marker: File,
    private val scope: CoroutineScope,
    private val model: () -> ChatModel?,
    /** Called after the last batch: shows the new texts when the language is the one in use. */
    private val onPack: (tag: String) -> Unit,
    private val onStart: () -> Unit = {},
    private val now: () -> Long = SystemClock::elapsedRealtime,
) {
    private val shown = MutableStateFlow<TranslationState?>(null)
    val state: StateFlow<TranslationState?> = shown.asStateFlow()
    private var job: Job? = null

    /** False when another language is being translated. */
    @Synchronized fun start(tag: String): Boolean {
        if (job?.isActive == true) return shown.value?.tag == tag
        shown.value = TranslationState(tag, 0, 0, TranslationState.Stage.Running)
        runCatching { marker.parentFile?.mkdirs(); marker.writeText(tag) }
        val before = job
        job = scope.launch {
            before?.join() // One that was stopped may still be saving its last batch.
            run(tag)
        }
        onStart()
        return true
    }

    /** What is translated stays. */
    @Synchronized fun stop() {
        marker.delete()
        job?.cancel()
        shown.update { if (it?.running == true) it.copy(stage = TranslationState.Stage.Stopped, waiting = false) else it }
    }

    /** Also stops a translation into [tag]. */
    suspend fun delete(tag: String) {
        if (state.value?.tag == tag) {
            stop()
            synchronized(this) { job }?.join()
            shown.value = null
        }
        packs.delete(tag)
        onPack(tag)
    }

    fun resume() {
        val tag = runCatching { marker.takeIf { it.isFile }?.readText()?.let(LanguagePack::tag) }.getOrNull() ?: return
        start(tag)
    }

    private suspend fun run(tag: String) {
        try {
            val model = model() ?: return end(tag, TranslationState.Stage.NoModel)
            var pack = packs.read(tag) ?: LanguagePack(tag, model.name, emptyMap())
            val missing = pack.missing(packs.english.values)
            shown.value = TranslationState(tag, 0, missing.size, TranslationState.Stage.Running)
            val translator = Translator(model, tag)
            val turn = Semaphore(AT_ONCE)
            val saving = Mutex()
            val pace = Pace(tag)
            var failure: Exception? = null
            coroutineScope {
                Translator.batches(missing).forEach { batch ->
                    launch {
                        turn.withPermit {
                            // After an error nothing new is asked. What is under way is paid for, so it is waited for and kept.
                            if (failure != null) return@withPermit
                            val result = try {
                                pace.ask { translator.translate(batch) }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                if (failure == null) failure = e
                                return@withPermit
                            }
                            saving.withLock {
                                val next = pack.copy(source = model.name.ifEmpty { pack.source }, lines = pack.lines + result.lines)
                                check(packs.save(next)) { "the language pack could not be saved" }
                                pack = next
                                shown.update { it?.copy(done = it.done + batch.size, refused = it.refused + result.refused.size) }
                            }
                        }
                    }
                }
            }
            onPack(tag)
            failure?.let { throw it }
            end(tag, TranslationState.Stage.Finished)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EzerLog.w("EzerLanguage", "translating stopped", e)
            end(tag, TranslationState.Stage.Failed, e.message)
        }
    }

    /**
     * Keeps to what the service allows. The model itself already tries again within seconds, which is not enough for a limit
     * by the minute: then one request at a time goes out, and a refused one waits a minute.
     */
    private inner class Pace(private val tag: String) {
        private val single = Mutex()
        @Volatile private var slow = false
        @Volatile private var calmAt = 0L
        @Volatile private var givenUp = false

        suspend fun <T> ask(request: suspend () -> T): T {
            if (!slow) try {
                return request()
            } catch (e: ModelError.RateLimited) {
                calmAt = now() + WAIT_MS
                slow = true
            }
            return single.withLock {
                if (!givenUp) repeat(WAITS) {
                    val rest = calmAt - now()
                    if (rest > 0) {
                        waiting(true)
                        delay(rest)
                        waiting(false)
                    }
                    try {
                        return@withLock request()
                    } catch (e: ModelError.RateLimited) {
                        calmAt = now() + WAIT_MS
                    }
                }
                givenUp = true // The others that wait their turn need not try for as long again.
                throw ModelError.RateLimited(null)
            }
        }

        private fun waiting(now: Boolean) = shown.update { if (it?.tag == tag) it.copy(waiting = now) else it }
    }

    private fun end(tag: String, stage: TranslationState.Stage, problem: String? = null) {
        marker.delete()
        shown.update { it?.takeIf { s -> s.tag == tag }?.copy(stage = stage, problem = problem, waiting = false) }
    }

    companion object {
        /** Quick without running into the limits of a small account. */
        private const val AT_ONCE = 3
        private const val WAIT_MS = 60_000L

        /** For one batch. A service that still refuses then has a limit by the day. */
        private const val WAITS = 5

        @Volatile private var made: TranslationWork? = null

        fun of(context: Context): TranslationWork = made ?: synchronized(this) {
            made ?: context.applicationContext.let { app ->
                val scope = AppScopeOwner.of(app)
                TranslationWork(
                    packs = LanguagePacks.of(app),
                    // Not part of a backup: restoring one must not spend the user's money.
                    marker = File(app.noBackupFilesDir, "translating"),
                    scope = CoroutineScope(scope.coroutineContext + Dispatchers.IO),
                    model = { TaskEnvironment.of(app).modelSnapshot(app, ModelSession.fresh()).oneShotMain },
                    onPack = {
                        LanguagePacks.show(app)
                        LanguagePacks.tellAndroid(app)
                    },
                    onStart = { TranslationService.start(app) },
                )
            }.also { made = it }
        }
    }
}
