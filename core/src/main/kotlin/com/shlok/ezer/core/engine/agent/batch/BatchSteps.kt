package com.shlok.ezer.core.engine.agent.batch

import com.shlok.ezer.core.engine.agent.context.jsonObjectIn
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.tool.REASON_NOTE
import com.shlok.ezer.core.tool.Until
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

const val DO_STEPS_TOOL = "do_steps"

/** [until]: what to wait for before the next step. */
data class BatchStep(val tool: String, val argsJson: String, val until: Until? = null)

/** What a model writes to have several steps done in one go. */
internal object BatchSteps {
    private const val EXPECT = "expect"
    private const val GONE = "expect_gone"
    private const val APP = "expect_app"
    private const val STABLE = "wait_stable"
    private const val TIMEOUT = "timeout_s"
    private const val MOST = 20
    private const val EXPECT_CHARS = 200
    private const val LONGEST_S = Until.MAX_MS / 1000
    private val FIELDS = setOf("tool", "args", EXPECT, GONE, APP, STABLE, TIMEOUT)

    private class Wrong(message: String) : Exception(message)

    /** Either the steps, or what is wrong with them. */
    fun parse(argsJson: String, available: Set<String>, batchable: List<String>): Pair<List<BatchStep>?, String?> = try {
        steps(argsJson, batchable.filter { it in available }) to null
    } catch (e: Wrong) {
        null to e.message
    }

    private fun steps(argsJson: String, allowed: List<String>): List<BatchStep> {
        val args = jsonObjectIn(argsJson.ifBlank { "{}" }) ?: throw Wrong("arguments: must be a JSON object")
        args.keys.find { it != "steps" && it != "reason" }?.let { throw Wrong("$it: unknown argument for $DO_STEPS_TOOL") }
        val steps = args["steps"] as? JsonArray ?: throw Wrong("steps: required, an array of 1-$MOST steps")
        if (steps.size !in 1..MOST) throw Wrong("steps: must have 1-$MOST items")
        return steps.mapIndexed { i, s -> Reader("steps[${i + 1}]", s as? JsonObject ?: throw Wrong("steps[${i + 1}]: must be an object with tool, args and optional expect")).step(allowed) }
    }

    private class Reader(val at: String, val step: JsonObject) {
        fun step(allowed: List<String>): BatchStep {
            step.keys.find { it !in FIELDS }?.let { wrong(it, "unknown field") }
            val tool = (step["tool"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: wrong("tool", "required")
            if (tool !in allowed) wrong("tool", "$tool cannot be batched; only ${allowed.joinToString()}")
            val args = step["args"] ?: JsonObject(emptyMap())
            if (args !is JsonObject) wrong("args", "must be an object")
            return BatchStep(tool, args.toString(), until())
        }

        private fun until(): Until? {
            val (appears, gone, app) = listOf(EXPECT, GONE, APP).map(::text)
            val stable = plain(STABLE, "true or false") { it.booleanOrNull } ?: false
            val seconds = plain(TIMEOUT, "a number of seconds, 1-$LONGEST_S") { p -> p.doubleOrNull?.takeIf { it in 1.0..LONGEST_S.toDouble() } }
            if (appears == null && gone == null && app == null && !stable) {
                if (seconds != null) wrong(TIMEOUT, "only goes with $EXPECT, $GONE, $APP or $STABLE")
                return null
            }
            return Until(appears, gone, app, stable, seconds?.let { (it * 1000).toLong() } ?: Until.DEFAULT_MS)
        }

        private fun text(name: String): String? {
            val value = step[name] ?: return null
            if (value !is JsonPrimitive) wrong(name, "must be a string")
            if (!value.isString || value.content.isBlank()) wrong(name, "must be a non-blank string")
            if (value.content.length > EXPECT_CHARS) wrong(name, "must be at most $EXPECT_CHARS characters")
            return value.content
        }

        private fun <T> plain(name: String, what: String, read: (JsonPrimitive) -> T?): T? {
            val value = step[name] ?: return null
            return (value as? JsonPrimitive)?.takeIf { !it.isString }?.let(read) ?: wrong(name, "must be $what")
        }

        private fun wrong(field: String, what: String): Nothing = throw Wrong("$at.$field: $what")
    }

    /** The same words for a wait as the model used. */
    fun fields(u: Until): Map<String, JsonElement> = buildJsonObject {
        u.appears?.let { put(EXPECT, it) }
        u.gone?.let { put(GONE, it) }
        u.place?.let { put(APP, it) }
        if (u.stable) put(STABLE, true)
        put(TIMEOUT, u.timeoutMs / 1000.0)
    }

    /** For the record: what was typed in a step may be a secret. */
    fun redactArgs(argsJson: String): String {
        val args = jsonObjectIn(argsJson)
        val steps = args?.get("steps") as? JsonArray ?: return Redactor.text(argsJson)
        fun hidden(step: JsonElement): JsonElement {
            val own = (step as? JsonObject)?.get("args") as? JsonObject
            return if (own == null || "text" !in own) step else JsonObject(step + ("args" to JsonObject(own + ("text" to JsonPrimitive("***")))))
        }
        return Redactor.text(JsonObject(args + ("steps" to JsonArray(steps.map(::hidden)))).toString())
    }

    fun spec(batchable: List<String>) = ToolSpec(DO_STEPS_TOOL, Prompts.tool("do_steps"), buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("steps") {
                put("type", "array"); put("minItems", 1); put("maxItems", MOST)
                put("items", stepSchema(batchable))
            }
            putJsonObject("reason") { put("type", "string"); put("description", REASON_NOTE) }
        }
        putJsonArray("required") { add("steps") }
        put("additionalProperties", false)
    }.toString())

    private fun stepSchema(batchable: List<String>) = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            fun text(name: String, what: String) = putJsonObject(name) { put("type", "string"); put("maxLength", EXPECT_CHARS); put("description", what) }
            putJsonObject("tool") { put("type", "string"); put("enum", buildJsonArray { batchable.forEach { add(it) } }) }
            putJsonObject("args") { put("type", "object"); put("description", "The arguments that tool takes on its own.") }
            text(EXPECT, "Optional: after this step, wait until an element's name contains this text. Text already on screen before the step also matches, so pick text the step brings up.")
            text(GONE, "Optional: wait until no element's name contains this text (a loading or progress label).")
            text(APP, "Optional: wait until the app in front (package name) or the page address contains this.")
            putJsonObject(STABLE) { put("type", "boolean"); put("description", "Optional: wait until the screen stops changing.") }
            putJsonObject(TIMEOUT) {
                put("type", "number"); put("minimum", 1); put("maximum", LONGEST_S)
                put("description", "Optional: longest wait for this step's conditions, in seconds (default ${Until.DEFAULT_MS / 1000}).")
            }
        }
        putJsonArray("required") { add("tool"); add("args") }
        put("additionalProperties", false)
    }
}
