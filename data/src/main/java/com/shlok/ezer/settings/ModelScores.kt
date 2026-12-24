package com.shlok.ezer.settings

import android.content.Context
import android.content.SharedPreferences
import com.shlok.ezer.contracts.AppScopeOwner
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.model.bench.BenchScore
import com.shlok.ezer.core.model.bench.ModelBench
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** The exercises for the user's models, one model after the other. It goes on when the page is left, and what is done stays. */
class ModelScores(private val prefs: SharedPreferences, private val scope: CoroutineScope, private val model: (configId: String) -> ChatModel?) {
    /** [running] is the model at work with [step] exercises done. [errors] says why a model could not be tried. */
    data class State(val scores: Map<String, BenchScore> = emptyMap(), val running: String? = null, val step: Int = 0, val waiting: List<String> = emptyList(), val errors: Map<String, String> = emptyMap())

    private val _state = MutableStateFlow(State(scores = read()))
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null

    @Synchronized fun start(configIds: List<String>) {
        if (job?.isActive == true || configIds.isEmpty()) return
        _state.update { it.copy(waiting = configIds, errors = it.errors - configIds.toSet()) }
        job = scope.launch {
            try {
                for (id in configIds) {
                    _state.update { it.copy(running = id, step = 0, waiting = it.waiting - id) }
                    try {
                        val chat = model(id) ?: throw IllegalStateException()
                        val score = withContext(Dispatchers.IO) { ModelBench.run(chat) { n -> _state.update { it.copy(step = n) } } }
                        _state.update { it.copy(scores = it.scores + (id to score)) }
                        write()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        _state.update { it.copy(errors = it.errors + (id to e.message.orEmpty())) }
                    }
                }
            } finally {
                _state.update { it.copy(running = null, step = 0, waiting = emptyList()) }
            }
        }
    }

    /** Half a round is no score, so the model at work keeps the one it had. */
    @Synchronized fun stop() {
        job?.cancel()
    }

    private fun read(): Map<String, BenchScore> = runCatching {
        prefs.getString(KEY, null)?.let { JSON.decodeFromString<Map<String, BenchScore>>(it) }
    }.getOrNull().orEmpty().filterValues { it.version == ModelBench.VERSION && it.of > 0 }

    private fun write() = prefs.edit().putString(KEY, JSON.encodeToString(_state.value.scores)).apply()

    companion object {
        private const val KEY = "scores"
        private val JSON = Json { ignoreUnknownKeys = true }
        @Volatile private var shared: ModelScores? = null

        fun get(context: Context): ModelScores = shared ?: synchronized(this) {
            shared ?: context.applicationContext.let { app ->
                ModelScores(app.getSharedPreferences("model_scores", Context.MODE_PRIVATE), AppScopeOwner.of(app)) { ProviderStore.get(app).modelForRoleConfig(ModelRole.Main, it) }
            }.also { shared = it }
        }
    }
}
