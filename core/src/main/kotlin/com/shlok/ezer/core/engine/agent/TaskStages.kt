package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.prompt.Prompts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

data class TaskStage(val name: String, val app: String? = null)

class TaskStages(
    private val model: ChatModel? = null,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
) {
    private val planned = mutableListOf<TaskStage>()
    private var currentIndex = 0

    fun stages(): List<TaskStage> = planned.toList()

    fun orderedApps(): List<String> =
        planned.mapNotNull { it.app }.distinct()

    fun current(): TaskStage? = planned.getOrNull(currentIndex)

    fun reported(name: String?) {
        if (name.isNullOrBlank()) return
        val idx = planned.indexOfFirst { it.name.equals(name.trim(), ignoreCase = true) }
        if (idx >= 0) {
            currentIndex = idx
        }
    }

    suspend fun planIfNeeded(goal: String): List<TaskStage> {
        if (planned.isNotEmpty() || model == null) return planned
        val system = try {
            Prompts.role("task_stages")
        } catch (_: Exception) {
            "Return a JSON array of 1 to 9 short task stage strings."
        }
        val text = withTimeoutOrNull(timeoutMs) {
            try {
                val reply = model.complete(
                    system = system,
                    messages = listOf(Message(Role.User, listOf(Part.Text(goal)), Author.Ezer)),
                    tools = emptyList(),
                )
                reply.parts.filterIsInstance<Part.Text>().joinToString("\n") { it.text }.trim()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        } ?: return emptyList()

        val parsed = parseArray(text)
        if (parsed.size in 1..MAX_STAGES) {
            planned.clear()
            parsed.forEach { planned += TaskStage(it.take(MAX_COMPACT)) }
        }
        return planned
    }

    private fun parseArray(raw: String): List<String> {
        val start = raw.indexOf('[')
        val end = raw.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()
        return try {
            val arr = Json.parseToJsonElement(raw.substring(start, end + 1)) as? JsonArray ?: return emptyList()
            arr.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 6_000L
        const val MAX_COMPACT = 14
        const val MAX_STAGES = 9
    }
}
