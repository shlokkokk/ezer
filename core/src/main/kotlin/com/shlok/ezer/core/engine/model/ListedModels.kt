package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.scalar
import com.shlok.ezer.core.engine.net.str
import com.shlok.ezer.core.model.ListedModel
import com.shlok.ezer.core.model.ModelEndpoint
import com.shlok.ezer.core.model.ModelProtocol
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Reads one entry of a model list. What an entry does not say stays unknown. Null when it is no model to offer. */
internal fun interface ListedModels {
    fun read(entry: JsonObject): ListedModel?

    /** The many services that speak like OpenAI. [base] is where the list came from. */
    class OpenAi(private val base: HttpUrl) : ListedModels {
        override fun read(entry: JsonObject): ListedModel? {
            val id = entry.name("id", "slug") ?: return null
            // Entries which the service itself keeps out of its menus.
            if (entry.str("visibility").let { it != null && it != "list" }) return null
            val can = entry.obj("capabilities")
            val parameters = entry.texts("supported_parameters")
            val shape = entry.obj("architecture")
            val kinds = shape?.str("modality")?.split("->")
            val input = shape?.texts("input_modalities") ?: entry.obj("modalities")?.texts("input") ?: entry.texts("input_modalities") ?: kinds?.first()?.split('+')
            val output = shape?.texts("output_modalities") ?: entry.obj("modalities")?.texts("output") ?: kinds?.getOrNull(1)?.split('+')
            val efforts = entry.levels("supported_reasoning_levels") ?: can?.obj("reasoning")?.levels("effort") ?: entry.obj("effort")?.levels("supported_levels")
            val apis = entry.obj("api").orEmpty()
            val endpoint = endpoint(apis)
            return ListedModel(
                id, entry.name("display_name", "name").orEmpty(),
                toolCalls = parameters?.let { "tools" in it } ?: can?.flag("tools") ?: can?.flag("function_calling") ?: can?.flag("tool_calls"),
                vision = input?.let { all -> all.any { it == "image" || it.startsWith("image/") } } ?: can?.flag("vision") ?: entry.flag("supports_image_in"),
                contextTokens = entry.tokens("context_length") ?: entry.tokens("context_window") ?: entry.tokens("max_context_length") ?: entry.obj("limit")?.tokens("context"),
                reasoning = parameters?.let { all -> all.any { it == "reasoning" || it == "include_reasoning" } } ?: efforts?.isNotEmpty() ?: can?.flag("reasoning") ?: entry.flag("supports_reasoning"),
                endpoint = endpoint,
                unsupportedApis = if (endpoint == null) apis.keys.toList() else emptyList(),
                chat = CHATS[entry.str("type")?.lowercase()] ?: if (output != null && "text" !in output) false else null,
                reasoningEfforts = efforts,
                protocols = entry.texts("supported_endpoints")?.mapNotNull(ModelProtocol::ofPath)?.distinct()?.ifEmpty { null },
            )
        }

        /** The first protocol in our own order. The key goes there, so never from https down to http. */
        private fun endpoint(apis: Map<String, JsonElement>): ModelEndpoint? = ModelProtocol.entries.firstNotNullOfOrNull { protocol ->
            val api = apis[protocol.wire] as? JsonObject
            val url = api?.str("base_url")?.takeIf { text -> text.toHttpUrlOrNull()?.let { it.isHttps || !base.isHttps } == true }
            url?.let { ModelEndpoint(protocol, it, api.obj("compatibility")?.str("reasoning_field")?.takeIf { field -> field in REASONING_FIELDS }) }
        }
    }

    /** The search of Cloudflare, which was asked for text models only. */
    object Cloudflare : ListedModels {
        override fun read(entry: JsonObject): ListedModel? {
            val id = entry.name("name") ?: return null
            val facts = entry.objects("properties").mapNotNull { fact -> fact.str("property_id")?.let { it to fact.scalar("value") } }.toMap()
            return ListedModel(
                id, id.removePrefix("@cf/"), toolCalls = facts["function_calling"]?.toBooleanStrictOrNull(), vision = facts["vision"]?.toBooleanStrictOrNull(),
                contextTokens = facts["context_window"]?.toIntOrNull()?.takeIf { it > 0 }, reasoning = facts["reasoning"]?.toBooleanStrictOrNull(), chat = true,
            )
        }
    }

    object Anthropic : ListedModels {
        override fun read(entry: JsonObject): ListedModel? {
            val id = entry.name("id") ?: return null
            val can = entry.obj("capabilities")
            val types = can?.obj("thinking")?.obj("types")?.supported()
            val effort = can?.obj("effort")
            return ListedModel(
                id, entry.name("display_name").orEmpty(), vision = can?.flag("image_input"), contextTokens = entry.tokens("max_input_tokens"), reasoning = can?.flag("thinking"),
                // An effort can only be chosen together with adaptive thinking.
                reasoningEfforts = types?.let { if ("adaptive" in it && effort?.flag("supported") == true) effort.supported().let { given -> EFFORTS.filter { level -> level in given } } else emptyList() },
                thinkingTypes = types,
            )
        }

        private fun JsonObject.supported(): List<String> = keys.filter { obj(it)?.flag("supported") == true }
    }

    object Gemini : ListedModels {
        override fun read(entry: JsonObject): ListedModel? {
            val id = entry.name("name")?.removePrefix("models/")?.ifBlank { null } ?: return null
            if (entry.texts("supportedGenerationMethods").let { it != null && "generateContent" !in it }) return null
            return ListedModel(id, entry.name("displayName").orEmpty(), contextTokens = entry.tokens("inputTokenLimit"), reasoning = entry.flag("thinking"))
        }
    }
}

private val EFFORTS = listOf("low", "medium", "high", "xhigh", "max")
private val REASONING_FIELDS = setOf("reasoning_content", "reasoning")
private val CHATS = listOf("llm", "vlm", "chat", "language", "code", "text").associateWith { true } +
    listOf("embedding", "embeddings", "image", "audio", "video", "rerank", "reranker", "moderation", "tts", "stt").associateWith { false }

private fun JsonObject.name(vararg keys: String): String? = keys.firstNotNullOfOrNull { key -> str(key)?.takeIf { it.isNotBlank() } }
private fun JsonObject.tokens(key: String): Int? = scalar(key)?.toIntOrNull()?.takeIf { it > 0 }
private fun JsonObject.texts(key: String): List<String>? = (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content }

/** `true`, or an object that says so. */
private fun JsonObject.flag(key: String): Boolean? = when (val given = this[key]) {
    is JsonPrimitive -> given.booleanOrNull.takeUnless { given.isString }
    is JsonObject -> (given["supported"] as? JsonPrimitive)?.booleanOrNull
    else -> null
}

/** Names of efforts, given alone or as `{"effort": name}`. */
private fun JsonObject.levels(key: String): List<String>? =
    (this[key] as? JsonArray)?.mapNotNull { if (it is JsonObject) it.str("effort") else (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content }?.distinct()
