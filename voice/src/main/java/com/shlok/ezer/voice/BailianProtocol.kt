package com.shlok.ezer.voice

import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

internal class BailianProtocol(private val model: String, private val language: AsrLanguage = AsrLanguage.Auto) : LiveAsrProtocol {
    private val taskId = UUID.randomUUID().toString().replace("-", "")
    private val sentences = sortedMapOf<Int, String>()
    private val ended = mutableSetOf<Int>()

    override val packetGapMs = 50L

    override fun opening() = listOf(buildJsonObject {
        putJsonObject("header") {
            put("action", "run-task"); put("task_id", taskId); put("streaming", "duplex")
        }
        putJsonObject("payload") {
            put("task_group", "audio"); put("task", "asr"); put("function", "recognition"); put("model", model)
            putJsonObject("parameters") {
                put("format", "pcm"); put("sample_rate", 16000)
                if (language != AsrLanguage.Auto) put("language_hints", kotlinx.serialization.json.buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(language.code)) })
                if (model.startsWith("qwen-audio")) put("intermediate_result_enabled", true)
                else put("heartbeat", true)
            }
            putJsonObject("input") {}
        }
    }.toString())

    override fun closing() = listOf(buildJsonObject {
        putJsonObject("header") {
            put("action", "finish-task"); put("task_id", taskId); put("streaming", "duplex")
        }
        putJsonObject("payload") { putJsonObject("input") {} }
    }.toString())

    override fun read(message: String): LiveAsrUpdate {
        val root = Json.parseToJsonElement(message).jsonObject
        val header = root["header"] as? JsonObject ?: return LiveAsrUpdate.None
        return when (header["event"]?.jsonPrimitive?.contentOrNull) {
            "task-started" -> LiveAsrUpdate.Started
            "task-finished" -> LiveAsrUpdate.Ended(joinAsr(sentences.values.toList()))
            "task-failed" -> {
                val code = header["error_code"]?.jsonPrimitive?.contentOrNull ?: "unknown"
                throw LiveAsrError(code, auth = AUTH_CODES.any { code.contains(it, ignoreCase = true) })
            }
            "result-generated" -> sentence(root)
            else -> LiveAsrUpdate.None
        }
    }

    private fun sentence(root: JsonObject): LiveAsrUpdate {
        val s = root["payload"]?.jsonObject?.get("output")?.jsonObject?.get("sentence") as? JsonObject ?: return LiveAsrUpdate.None
        if (s["heartbeat"]?.jsonPrimitive?.booleanOrNull == true) return LiveAsrUpdate.None
        val text = s["text"]?.jsonPrimitive?.contentOrNull?.trim() ?: return LiveAsrUpdate.None
        val id = s["sentence_id"]?.jsonPrimitive?.intOrNull ?: (sentences.keys.lastOrNull() ?: 1)
        if (id in ended && s["sentence_end"]?.jsonPrimitive?.booleanOrNull != true) return LiveAsrUpdate.None
        sentences[id] = text
        if (s["sentence_end"]?.jsonPrimitive?.booleanOrNull == true) ended += id
        val open = sentences.keys.filter { it !in ended }
        return LiveAsrUpdate.Text(
            joinAsr(sentences.filterKeys { it in ended }.values.toList()),
            joinAsr(open.map { sentences.getValue(it) }),
        )
    }

    companion object {
        const val DEFAULT_MODEL = "fun-asr-realtime"

        
        val MODELS = listOf("fun-asr-realtime", "paraformer-realtime-v2", "qwen-audio-3.1-asr-flash-message")

        private val AUTH_CODES = listOf("ApiKey", "Access", "Arrearage", "Unauthorized", "Forbidden", "Permission")

        
        fun workspace(input: String): String? {
            val raw = input.trim().lowercase()
            if (raw.isEmpty()) return ""
            if (!raw.matches(Regex("[a-z0-9-]{1,63}")) || raw.startsWith("-") || raw.endsWith("-")) return null
            val id = if (raw.startsWith("llm-")) raw else "llm-$raw"
            return id.takeIf { it.length <= 63 && it != "llm-" }
        }

        
        fun validModel(model: String): Boolean = model.trim().matches(Regex("[A-Za-z0-9._-]{1,80}"))
    }
}

enum class BailianRegion(val endpoint: String, val maas: String) {
    Singapore("wss://dashscope-intl.aliyuncs.com/api-ws/v1/inference", "ap-southeast-1");

    
    fun endpoint(workspace: String): String =
        if (workspace.isEmpty()) endpoint else "wss://$workspace.$maas.maas.aliyuncs.com/api-ws/v1/inference"
}
