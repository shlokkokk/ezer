package com.shlok.ezer.core.engine.calls

import com.shlok.ezer.core.calls.PhoneCallPort
import com.shlok.ezer.core.calls.PhoneCallScene
import com.shlok.ezer.core.calls.PhoneCallTask
import com.shlok.ezer.core.calls.PhoneCallTemplate
import com.shlok.ezer.core.engine.tool.ArgError
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

object CallTaskCodec {
    const val CALL_TASK_FIELD = "task"
    const val CALL_ID_FIELD = "call_id"
    const val MAX_CALL_ID_LENGTH = 64

    const val GOAL_LIMIT = 400
    const val QUESTION_COUNT_LIMIT = 8
    const val QUESTION_LIMIT = 200
    const val CONTEXT_LIMIT = 1_000
    const val CONSTRAINT_LIMIT = 600
    private const val SCENE_FIELD = "scene"

    private val ALLOWED_FIELDS = setOf("goal", "questions", "context", "constraints", SCENE_FIELD)

    val schema: JsonObject = buildJsonObject {
        put("type", "object")
        put(
            "description",
            "The user's instructions for this call only. Include task whenever the user provided an objective. Do not invent instructions.",
        )
        putJsonObject("properties") {
            put("goal", stringSchema("The user's goal for this call.", GOAL_LIMIT, min = 1))
            putJsonObject("questions") {
                put("type", "array")
                put("description", "Specific questions the user asked the assistant to ask, in order.")
                put("maxItems", QUESTION_COUNT_LIMIT)
                put("items", stringSchema("One question to ask.", QUESTION_LIMIT, min = 1))
            }
            put("context", stringSchema("Relevant background the user supplied for this call.", CONTEXT_LIMIT))
            put("constraints", stringSchema("Limits the user gave, including what must not be promised or shared.", CONSTRAINT_LIMIT))
            putJsonObject(SCENE_FIELD) {
                put("type", "string")
                put(
                    "description",
                    "Only when the call uses one of the user's saved call templates that has a scene: that scene, exactly as listed. Omit otherwise.",
                )
                putJsonArray("enum") { PhoneCallScene.entries.forEach { add(it.id) } }
            }
        }
        putJsonArray("required") { add("goal") }
        put("additionalProperties", false)
    }

    fun parse(value: JsonElement?): PhoneCallTask? {
        if (value == null) return null
        val obj = value as? JsonObject ?: throw ArgError(CALL_TASK_FIELD, "must be an object")
        val unknown = obj.keys.firstOrNull { it !in ALLOWED_FIELDS }
        if (unknown != null) {
            throw ArgError(CALL_TASK_FIELD, "only goal, questions, context, constraints and scene are allowed")
        }
        val goal = parseField(obj["goal"], "task.goal", GOAL_LIMIT, min = 1)
        val questions = obj["questions"]?.let { el ->
            val arr = el as? JsonArray ?: throw ArgError("task.questions", "must be an array of strings")
            if (arr.size > QUESTION_COUNT_LIMIT) {
                throw ArgError("task.questions", "must contain at most $QUESTION_COUNT_LIMIT items")
            }
            Collections.unmodifiableList(arr.map { parseField(it, "task.questions", QUESTION_LIMIT, min = 1) })
        }.orEmpty()
        val context = parseField(obj["context"], "task.context", CONTEXT_LIMIT)
        val constraints = parseField(obj["constraints"], "task.constraints", CONSTRAINT_LIMIT)
        val scene = obj[SCENE_FIELD]?.let { el ->
            val id = parseField(el, "task.scene", max = 32, min = 1)
            PhoneCallScene.of(id)
                ?: throw ArgError("task.scene", "must be one of ${PhoneCallScene.entries.joinToString { it.id }}")
        }
        return PhoneCallTask(
            goal = goal,
            questions = questions,
            context = context,
            constraints = constraints,
            scene = scene,
        )
    }

    private fun parseField(value: JsonElement?, field: String, max: Int, min: Int = 0): String {
        if (value == null && min == 0) return ""
        val text = (value as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
            ?: throw ArgError(field, "must be a string")
        if (text.length < min) throw ArgError(field, "must not be blank")
        if (text.length > max) throw ArgError(field, "must be at most $max characters")
        return text
    }

    private fun stringSchema(description: String, max: Int, min: Int = 0): JsonObject = buildJsonObject {
        put("type", "string")
        put("description", description)
        if (min > 0) put("minLength", min)
        put("maxLength", max)
    }
}

internal fun safeTemplates(port: PhoneCallPort): List<PhoneCallTemplate> = try {
    port.callTemplates()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    emptyList()
}
