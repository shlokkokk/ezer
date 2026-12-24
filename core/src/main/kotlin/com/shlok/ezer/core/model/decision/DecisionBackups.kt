package com.shlok.ezer.core.model.decision

import com.shlok.ezer.core.model.ModelSwitches
import com.shlok.ezer.core.model.withBackups
import kotlinx.serialization.json.JsonElement

class NamedDecisionModel(val name: String, val model: DecisionModel)

/** A decision model with backups. A request that is wrong by itself is not sent to the next service. */
class DecisionModelWithBackups(
    private val models: List<NamedDecisionModel>,
    private val switches: ModelSwitches? = null,
) : DecisionModel {
    override suspend fun choose(
        state: JsonElement,
        instructions: String,
        options: Map<String, String>,
        applicability: String?,
    ): DecisionChoice = withBackups(models, { it.name }, switches, ::mayMoveOn) {
        it.model.choose(state, instructions, options, applicability)
    }

    private fun mayMoveOn(e: Throwable): Boolean = when (e) {
        is DecisionError.Network, is DecisionError.InvalidResponse -> true
        is DecisionError.Http -> e.status in KEY_OR_MODEL || e.status >= 500
        else -> false
    }

    private companion object {
        val KEY_OR_MODEL = setOf(401, 402, 403, 404, 408, 429)
    }
}
