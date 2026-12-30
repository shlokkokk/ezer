package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.engine.tool.EngineTool
import com.shlok.ezer.core.engine.tool.FormerNames
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.engine.tool.ToolBook
import com.shlok.ezer.core.engine.tool.flagAt
import com.shlok.ezer.core.tool.EvidenceLog
import com.shlok.ezer.core.engine.tool.ToolRunner
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.safety.gate.SecretText
import com.shlok.ezer.core.tool.ActionPass
import com.shlok.ezer.core.tool.ToolDispatcher
import com.shlok.ezer.core.tool.ToolExecution
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals

/** The present tools and the new ones, given the same calls. Every difference is collected, and only the named ones may be there. */
internal class OldNew(task: ToolDispatcher, tools: List<EngineTool>, private val shape: (ToolExecution) -> ToolExecution = { it }) {
    val book = ToolBook(tools, emptyList()) { error(it) }
    val old = task.withFormerGeneral()
    private val runner = ToolRunner(book, FormerNames(emptyList()), SecretText())
    val differences = ArrayList<String>()

    fun sheets() {
        val before = old.definitions().associateBy { it.name }
        for (now in book.offered()) assertEquals(now.name, before[now.name].toString().replace(", ", ",\n"), now.toString().replace(", ", ",\n"))
        for (now in book.tools()) {
            val was = old.declared(now.name)!!
            assertEquals(now.name,
                listOf(was.verb, was.risk, was.label, was.offScreen, was.batchable, was.routable, was.yieldsToSteer, was.boundedInside, was.composite, was.withScreens, was.sandboxCallable),
                listOf(now.verb, now.risk, now.label, now.offScreen, now.batchable, now.routable, now.yields, now.boundsItself, now.composite, now.withScreens, now.sandboxCallable))
        }
    }

    suspend fun call(name: String, args: String) {
        val call = Part.ToolCall("c", name, args)
        val before = old.execute(call, ActionPass(), 1)
        // The present tools hand some of their notes over in a second step.
        val more = old.declared(name)?.takeIf { before.content.flagAt("ok") == true }?.observations(ToolArgs.parseOrNone(args), before, EvidenceLog()).orEmpty()
        val was = facts(shape(before.with(observations = before.observations + more)))
        val now = facts(shape(runner.run(call, 1)))
        if (was != now) differences += "$name ${args.take(120)}\n" + was.zip(now).filter { it.first != it.second }.joinToString("\n") { (a, b) -> a.commonPrefixWith(b).length.let { "  - ${a.substring((it - 60).coerceAtLeast(0)).take(OLD)}\n  + ${b.substring((it - 60).coerceAtLeast(0)).take(OLD)}" } }
    }

    suspend fun new(name: String, args: String) = runner.run(Part.ToolCall("c", name, args), 1)

    private fun facts(r: ToolExecution): List<String> {
        var o = r.content - "moreTools"
        // Which argument is wrong stays the same, the words for it may change.
        if (o["error"]?.toString() == "\"invalid_arguments\"") o = o.mapValues { (k, v) -> if (k == "message") kotlinx.serialization.json.JsonPrimitive(v.toString().trim('"').substringBefore(':')) else v }
        return listOf(JsonObject(o).toString(), "${r.outcome}", r.observations.map { it.copy(step = 0, atMs = 0, id = 0) }.distinct().toString(),
            "${r.changed} ${r.committed} ${r.images.size} ${r.imageIds} ${r.followUpTools} ${r.waitMs}", "${r.record}")
    }

    fun expect(vararg wanted: String) {
        val open = differences.filter { d -> wanted.none { it in d } }
        assertEquals("", open.joinToString("\n\n"))
    }
}
private const val OLD = 9000
