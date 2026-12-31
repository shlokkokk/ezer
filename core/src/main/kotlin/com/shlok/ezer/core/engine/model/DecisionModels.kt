package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.agent.model.FailoverPolicy
import com.shlok.ezer.core.model.KeyLedger
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.model.decision.DecisionAnswer
import com.shlok.ezer.core.model.decision.DecisionChoice
import com.shlok.ezer.core.model.decision.DecisionConfig
import com.shlok.ezer.core.model.decision.DecisionError
import com.shlok.ezer.core.model.decision.DecisionModel
import com.shlok.ezer.core.model.decision.DecisionQuestion
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient

/** The decision model of Google. Takes several questions about one state at once. */
class GoogleDecisionModel(
    private val endpoint: String = DecisionConfig.GOOGLE_ENDPOINT, apiKey: String, model: String = DecisionConfig.GOOGLE_MODEL, http: OkHttpClient,
    onUsage: (Usage?, Int) -> Unit = { _, _ -> }, keySupplier: (() -> String?)? = null, keyLedger: KeyLedger? = null, outside: Outside = Outside(),
) : DecisionModel {
    private val line = DecisionLine(
        endpoint, model, http, Keys(apiKey, keySupplier, keyLedger), outside, onUsage, { checkedHeader("x-goog-api-key", it) }, { "input" to if (it is JsonPrimitive && it.isString) it else JsonPrimitive(it.toString()) }, strict = true,
    )

    override suspend fun choose(state: JsonElement, instructions: String, options: Map<String, String>, applicability: String?): DecisionChoice =
        checked { choose(state, instructions, options, applicability) }

    suspend fun evaluate(input: JsonElement, questions: Map<String, DecisionQuestion>): Map<String, DecisionAnswer> = checked { ask(input, questions) }

    /** The cloud platform of Google has another protocol and another kind of login. */
    private suspend fun <T> checked(ask: suspend DecisionLine.() -> T): T = if (DecisionConfig.isAiPlatformEndpoint(endpoint)) throw DecisionError.InvalidRequest() else line.ask()
}

/** Decision models that speak the SystemOne protocol. */
class SystemOneDecisionModel(
    endpoint: String, apiKey: String, model: String, http: OkHttpClient, keySupplier: (() -> String?)? = null, keyLedger: KeyLedger? = null,
    onUsage: (Usage?, Int) -> Unit = { _, _ -> }, outside: Outside = Outside(),
) : DecisionModel {
    private val line = DecisionLine(
        endpoint, model, http, Keys(apiKey, keySupplier, keyLedger), outside, onUsage, { checkedHeader("Authorization", "Bearer $it") }, { "state" to it }, strict = false,
    )

    override suspend fun choose(state: JsonElement, instructions: String, options: Map<String, String>, applicability: String?): DecisionChoice =
        line.choose(state, instructions, options, applicability)
}

class NamedDecisionModel(val name: String, val model: DecisionModel)

/** Asks the next model when one cannot answer. Another model would not like a wrong question better, so that ends it. */
class DecisionModelWithBackups(private val models: List<NamedDecisionModel>, private val switches: ModelSwitches? = null) : DecisionModel {
    override suspend fun choose(state: JsonElement, instructions: String, options: Map<String, String>, applicability: String?): DecisionChoice =
        withBackups(models, { it.name }, switches, ::mayMoveOn) { it.model.choose(state, instructions, options, applicability) }

    private fun mayMoveOn(e: Throwable) = (e is DecisionError && e !is DecisionError.InvalidRequest) || FailoverPolicy.canFailover(e)
}
