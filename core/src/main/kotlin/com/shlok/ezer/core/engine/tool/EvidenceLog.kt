package com.shlok.ezer.core.engine.tool

import com.shlok.ezer.core.engine.model.takeLastWhole
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.safety.verify.EvidenceLedger
import com.shlok.ezer.core.screen.observation.ObsForm
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.tool.ToolExecution
import kotlinx.serialization.json.JsonPrimitive

/** How much of one screen read is kept. */
internal const val MAX_READ_CHARS = EvidenceLedger.READ_CHARS

/** What one task has seen, heard and done so far. The check at its end judges the answer by this alone, so nothing gets in that did not happen. */
internal class EvidenceLog(private val clock: () -> Long = System::currentTimeMillis) {
    val ledger = EvidenceLedger()
    var step = 0

    /** Whole screens, newest last, to tell what changed. */
    val recentReads = ArrayDeque<String>()

    /** One line for each step and each takeover, for the check. */
    val actionLog = ArrayDeque<String>()

    /** What the user answered. It counts as true and is not looked up. */
    val userFacts = ArrayDeque<String>()

    /** App names by package. */
    val appLabels = mutableMapOf<String, String>()
    val takeovers = mutableListOf<String>()

    /** Files the task wrote itself: reading them back proves nothing. */
    val writtenPaths = mutableSetOf<String>()

    /** Null when it is not something seen: the words of the user are kept apart. */
    fun observe(seen: Observation): Observation? {
        if (seen.kind == ObsKind.UserSaid) {
            userFacts.push(shortened(seen.text), MOST_FACTS)
            return null
        }
        if (seen.form == ObsForm.Interface) recentReads.push(seen.text, MOST_READS)
        return ledger.add(seen, step, clock())
    }

    /** Text the task typed itself must not count as found on the screen. */
    fun noteTyped(text: String) = ledger.noteTyped(text)

    fun noteTakeover(line: String) {
        ledger.noteTakeover()
        takeovers += line
        actionLog.push(line, MOST_ACTIONS)
    }

    /** [wide]: the target is a command or an address, of which more is needed to know what was done. */
    fun logAction(label: String, name: String, target: String?, typed: String?, r: ToolExecution, wide: Boolean) {
        val on = listOfNotNull(target?.takeWhole(if (wide) WIDE_TARGET else TARGET), typed).joinToString(" ")
        actionLog.push("$label $name($on) ${effectOf(r)}", MOST_ACTIONS)
    }

    private fun effectOf(r: ToolExecution): String = when {
        r.content["ok"] == JsonPrimitive(true) -> if (r.changed == false) "screen unchanged" else "applied"
        else -> (r.content["error"] as? JsonPrimitive)?.content
            ?: (r.content["exitCode"] as? JsonPrimitive)?.let { "exit code ${it.content}" }
            ?: "failed"
    }

    private fun shortened(text: String): String =
        if (text.length <= FACT_CHARS) text else text.takeWhole(FACT_CHARS / 4 * 3) + "\n…(middle omitted)…\n" + text.takeLastWhole(FACT_CHARS / 4)

    private fun ArrayDeque<String>.push(line: String, most: Int) {
        addLast(line)
        while (size > most) removeFirst()
    }

    private companion object {
        const val MOST_READS = 3
        const val MOST_ACTIONS = 30
        const val MOST_FACTS = 6
        const val FACT_CHARS = EvidenceLedger.OUTPUT_CHARS
        const val TARGET = 40
        const val WIDE_TARGET = 120
    }
}
