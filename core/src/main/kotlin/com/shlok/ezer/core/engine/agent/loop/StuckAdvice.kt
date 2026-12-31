package com.shlok.ezer.core.engine.agent.loop

import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.safety.guard.GuardCode
import com.shlok.ezer.core.safety.guard.GuardVerdict
import com.shlok.ezer.core.safety.guard.Severity
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** [warnings]: since the last progress. [typed]: how often each text was typed at each place since then. */
internal data class StuckState(val warnings: Int = 0, val typed: Map<String, Int> = emptyMap())
internal data class StuckInput(val verdicts: List<GuardVerdict>, val typed: String?, val place: String?, val progressed: Boolean = false)

/** Tells a model that goes round in circles to say so instead of trying on. */
internal object StuckAdvice {
    private val STUCK = setOf(GuardCode.NoProgress, GuardCode.NoNewState, GuardCode.ReadLoop)

    fun next(s: StuckState, input: StuckInput): Pair<StuckState, String?> {
        val before = if (input.progressed) StuckState() else s
        val stuck = input.verdicts.filter { it.code in STUCK }
        val key = input.typed?.let { "${input.place}\u0000$it" }
        val times = key?.let { (before.typed[it] ?: 0) + 1 } ?: 0
        val after = StuckState(before.warnings + stuck.count { it.severity == Severity.Warn }, if (key == null) before.typed else before.typed + (key to times))
        return after to when {
            stuck.isEmpty() -> null
            after.warnings > 1 -> Feedback.format("give_up_advice", "answer_or_failure" to ANSWER_OR_FAILURE)
            times > 1 -> Feedback.format("repeated_input_advice", "text" to input.typed, "times" to times, "answer_or_failure" to ANSWER_OR_FAILURE)
            else -> null
        }
    }

    /** What was typed, when it is certain that it was and that it is no secret. */
    fun typedText(verb: Verb?, args: JsonObject, content: JsonObject?): String? {
        val worked = verb == Verb.TypeText && content?.get("ok") == JsonPrimitive(true) && content["secret"] == JsonPrimitive(false)
        return if (worked) (args["text"] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null } else null
    }
}
