package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.engine.safety.guard.GuardCode
import com.shlok.ezer.core.engine.safety.guard.GuardVerdict
import com.shlok.ezer.core.engine.safety.guard.Severity
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

data class StuckInput(
    val verdicts: List<GuardVerdict>,
    val typed: String?,
    val place: String?,
    val progressed: Boolean = false,
)

data class StuckState(
    val warnings: Int = 0,
    val typed: Map<String, Int> = emptyMap(),
)

data class StuckResult(
    val state: StuckState,
    val advice: String? = null,
)

object StuckAdvice {
    val STUCK_CODES: Set<GuardCode> = setOf(
        GuardCode.NoProgress,
        GuardCode.NoNewState,
        GuardCode.ReadLoop,
    )

    const val GIVE_UP_ADVICE = "Repeated attempts produced no progress. Try a different approach or explain the blocker to the user."
    const val REPEATED_INPUT_ADVICE = "The same text was already typed here with no progress. Check the target field or try a different step."

    fun next(s: StuckState, input: StuckInput): StuckResult {
        val baseWarnings = if (input.progressed) 0 else s.warnings
        val baseTyped = if (input.progressed) emptyMap() else s.typed

        val stuckWarnCount = input.verdicts.count { it.severity == Severity.Warn && it.code in STUCK_CODES }
        val warnings = baseWarnings + stuckWarnCount

        val typedMap = if (!input.typed.isNullOrBlank()) {
            val key = "${input.place.orEmpty()}\u0000${input.typed}"
            baseTyped + (key to ((baseTyped[key] ?: 0) + 1))
        } else {
            baseTyped
        }

        val hasStuckVerdict = input.verdicts.any { it.code in STUCK_CODES }
        val repeatedSameInput = if (!input.typed.isNullOrBlank()) {
            val key = "${input.place.orEmpty()}\u0000${input.typed}"
            (typedMap[key] ?: 0) >= 2
        } else {
            false
        }

        val advice = when {
            warnings >= 2 && hasStuckVerdict -> GIVE_UP_ADVICE
            repeatedSameInput && hasStuckVerdict -> REPEATED_INPUT_ADVICE
            else -> null
        }
        return StuckResult(StuckState(warnings, typedMap), advice)
    }

    fun typedText(verb: Verb?, args: JsonObject, content: JsonObject): String? {
        if (verb != Verb.TypeText) return null
        if (content["ok"]?.jsonPrimitive?.booleanOrNull != true) return null
        if (content["secret"]?.jsonPrimitive?.booleanOrNull != false) return null
        val text = args["text"]?.jsonPrimitive?.contentOrNull?.trim()
        return text?.takeIf { it.isNotEmpty() }
    }
}
