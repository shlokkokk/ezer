package com.shlok.ezer.settings

import android.content.Context
import android.content.SharedPreferences
import com.shlok.ezer.contracts.AppScopeOwner
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.model.bench.BenchScore
import com.shlok.ezer.core.engine.model.ModelBench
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
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * The exercises for the user's models. Models of different accounts are tested at the same time. Those of one [account] take turns:
 * free accounts allow only so many questions a minute, and a model that hits this limit would look worse than it is.
 * It goes on when the page is left, and what is done stays.
 */
class ModelScores(
    private val prefs: SharedPreferences, private val scope: CoroutineScope, private val account: (configId: String) -> String = { "" },
    private val model: (configId: String) -> ChatModel?,
) {
    /** [running] holds the models at work with the number of exercises done, [round] all models of this test. [errors] says why a model could not be tried. */
    data class State(
        val scores: Map<String, BenchScore> = emptyMap(), val running: Map<String, Int> = emptyMap(), val waiting: List<String> = emptyList(),
        val round: List<String> = emptyList(), val errors: Map<String, String> = emptyMap(),
    ) {
        val busy: Boolean get() = round.isNotEmpty()

        /** Models of this test that are through, with a score or an error. */
        val through: Int get() = round.count { it !in running && it !in waiting }

        /** From 0 to 1, counted in exercises. */
        val part: Float get() = if (round.isEmpty()) 0f else (through * ModelBench.size + running.values.sum()) / (round.size * ModelBench.size).toFloat()
    }

    private val _state = MutableStateFlow(State(scores = read()))
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null
    private val together = Semaphore(ACCOUNTS_AT_ONCE)

    @Synchronized fun start(configIds: List<String>) {
        if (job?.isActive == true || configIds.isEmpty()) return
        val ids = configIds.distinct()
        _state.update { it.copy(waiting = ids, round = ids, errors = it.errors - ids.toSet()) }
        job = scope.launch {
            try {
                coroutineScope {
                    ids.groupBy(account).values.forEach { turns -> launch { together.withPermit { turns.forEach { test(it) } } } }
                }
            } finally {
                _state.update { it.copy(running = emptyMap(), waiting = emptyList(), round = emptyList()) }
            }
        }
    }

    private suspend fun test(id: String) {
        _state.update { it.copy(running = it.running + (id to 0), waiting = it.waiting - id) }
        try {
            val chat = model(id) ?: throw IllegalStateException()
            val score = withContext(Dispatchers.IO) { ModelBench.run(chat) { n -> _state.update { it.copy(running = it.running + (id to n)) } } }
            _state.update { it.copy(scores = it.scores + (id to score), running = it.running - id) }
            write()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(errors = it.errors + (id to e.message.orEmpty()), running = it.running - id) }
        }
    }

    /** Half a round is no score, so a model at work keeps the one it had. */
    @Synchronized fun stop() {
        job?.cancel()
    }

    private fun read(): Map<String, BenchScore> = runCatching {
        prefs.getString(KEY, null)?.let { JSON.decodeFromString<Map<String, BenchScore>>(it) }
    }.getOrNull().orEmpty().filterValues { it.version == ModelBench.VERSION && it.of > 0 }

    /** Two models can end at the same moment. The later write has both. */
    @Synchronized private fun write() = prefs.edit().putString(KEY, JSON.encodeToString(_state.value.scores)).apply()

    companion object {
        private const val KEY = "scores"
        private const val ACCOUNTS_AT_ONCE = 6
        private val JSON = Json { ignoreUnknownKeys = true }
        @Volatile private var shared: ModelScores? = null

        fun get(context: Context): ModelScores = shared ?: synchronized(this) {
            shared ?: context.applicationContext.let { app ->
                ModelScores(app.getSharedPreferences("model_scores", Context.MODE_PRIVATE), AppScopeOwner.of(app), { id -> ProviderStore.get(app).configs.value.firstOrNull { it.id == id }?.providerId ?: id }) {
                    ProviderStore.get(app).modelForRoleConfig(ModelRole.Main, it)
                }
            }.also { shared = it }
        }
    }
}
