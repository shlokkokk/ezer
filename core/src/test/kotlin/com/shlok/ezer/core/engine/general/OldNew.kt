package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.engine.assembly.EngineAgentTool
import com.shlok.ezer.core.engine.tool.EngineTool
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.engine.tool.flagAt
import com.shlok.ezer.core.engine.tool.EvidenceLog
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.safety.gate.SecretText
import com.shlok.ezer.core.tool.ActionPass
import com.shlok.ezer.core.tool.ToolDispatcher
import com.shlok.ezer.core.tool.ToolExecution
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals

/** The present tools and the new ones, given the same calls. Every difference is collected, and only the named ones may be there. */
internal class OldNew(task: ToolDispatcher, tools: List<EngineTool>, private val shape: (ToolExecution) -> ToolExecution = { it }) {
    val old = task.withFormerGeneral()
    private val now = tools.map(::EngineAgentTool)
    private val new = com.shlok.ezer.core.engine.tool.ToolDispatcher(emptyList(), now, emptyList(), old.ctx.config, { com.shlok.ezer.core.engine.tool.NoSurfaces })
    val differences = ArrayList<String>()

    /** [added]: by tool, arguments that did not exist before. They must be there, must not be required, and everything else must be the same. */
    fun sheets(added: Map<String, Set<String>> = emptyMap()) {
        val before = old.definitions().associateBy { it.name }
        for (now in new.offeredNow().map { spec -> added[spec.name]?.let { without(spec, it) } ?: spec }) assertEquals(now.name, before[now.name].toString().replace(", ", ",\n"), now.toString().replace(", ", ",\n"))
        for (now in now) {
            val was = old.declared(now.name)!!
            assertEquals(now.name,
                listOf(was.verb, was.risk, was.label, was.offScreen, was.batchable, was.routable, was.yieldsToSteer, was.boundedInside, was.composite, was.withScreens, was.sandboxCallable),
                listOf(now.verb, now.risk, now.label, now.offScreen, now.batchable, now.routable, now.yieldsToSteer, now.boundedInside, now.composite, now.withScreens, now.sandboxCallable))
        }
    }

    suspend fun call(name: String, args: String) {
        val call = Part.ToolCall("c", name, args)
        val before = old.execute(call, ActionPass(), 1)
        val was = facts(shape(before))
        val now = facts(shape(new.execute(call, ActionPass(), 1)))
        if (was != now) differences += "$name ${args.take(120)}\n" + was.zip(now).filter { it.first != it.second }.joinToString("\n") { (a, b) -> a.commonPrefixWith(b).length.let { "  - ${a.substring((it - 60).coerceAtLeast(0)).take(OLD)}\n  + ${b.substring((it - 60).coerceAtLeast(0)).take(OLD)}" } }
    }

    suspend fun new(name: String, args: String) = new.execute(Part.ToolCall("c", name, args), ActionPass(), 1)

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

/** What the web tools take that they did not take before. */
internal val SEVERAL_LOOKUPS = mapOf("web_search" to setOf("more"), "web_fetch" to setOf("more"))

/** [spec] without the arguments in [added], which must be there and must not be required. */
internal fun without(spec: ToolSpec, added: Set<String>): ToolSpec {
    val schema = Json.parseToJsonElement(spec.parametersJsonSchema) as JsonObject
    val fields = schema.getValue("properties") as JsonObject
    assertEquals(spec.name, added, fields.keys intersect added)
    return spec.copy(parametersJsonSchema = JsonObject(schema + ("properties" to JsonObject(fields - added))).toString())
}
