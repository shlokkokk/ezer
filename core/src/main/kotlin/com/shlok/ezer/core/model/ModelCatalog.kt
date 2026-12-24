package com.shlok.ezer.core.model

import com.shlok.ezer.core.net.jsonObjectOrNull
import com.shlok.ezer.core.net.str
import com.shlok.ezer.core.net.ProxyFailure
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

data class ListedModel(
    val id: String,
    val displayName: String = "",
    val toolCalls: Boolean? = null,
    val vision: Boolean? = null,
    val contextTokens: Int? = null,
    val reasoning: Boolean? = null,
    val endpoint: ModelEndpoint? = null,
    val unsupportedApis: List<String> = emptyList(),
    val chat: Boolean? = null,
    
    val reasoningEfforts: List<String>? = null,
    
    val thinkingTypes: List<String>? = null,
    
    val protocols: List<ModelProtocol>? = null,
) {
    val usable: Boolean get() = endpoint != null || unsupportedApis.isEmpty()
}

enum class ModelProtocol(val wire: String) {
    
    ChatCompletions("chat-completions"),
    
    Messages("messages"),
    
    GenerateContent("generate-content"),
    
    Responses("responses");

    companion object {
        fun of(wire: String?): ModelProtocol? = entries.firstOrNull { it.wire == wire }

        
        fun ofPath(path: String?): ModelProtocol? {
            val p = path?.trim()?.trimEnd('/')?.lowercase() ?: return null
            return when {
                p.endsWith("/chat/completions") -> ChatCompletions
                p.endsWith("/messages") -> Messages
                p.endsWith("/responses") -> Responses
                p.endsWith(":generatecontent") -> GenerateContent
                else -> null
            }
        }
    }
}

data class ModelEndpoint(val protocol: ModelProtocol, val baseUrl: String, val reasoningField: String? = null) {
    
    val adapterBaseUrl: String
        get() {
            val url = baseUrl.trim().trimEnd('/')
            return when (protocol) {
                ModelProtocol.ChatCompletions, ModelProtocol.Responses -> url
                ModelProtocol.Messages -> url.removeSuffix("/v1")
                ModelProtocol.GenerateContent -> url.removeSuffix("/v1beta")
            }
        }
}

enum class ListFailure(val text: String) {
    BadUrl("Invalid endpoint URL. It must start with http:// or https://"),
    Auth("The API key is invalid or lacks permission"),
    
    IllegalKey("The API key contains unusable characters. Paste only the key itself"),
    Quota("The account quota is used up"),
    RateLimited("Too many requests. Try again later"),
    Network("Cannot reach this address. Check the network and the endpoint URL"),
    ProxyUnreachable("Cannot reach the network proxy, or the proxy did not forward this request. Check Settings › App › Advanced › Network proxy"),
    ProxyAuth("The network proxy rejected the username or password. Check Settings › App › Advanced › Network proxy"),
    NotSupported("This service does not provide a model list"),
    Server("The service had a temporary error. Try again later"),
    BadResponse("Could not understand the response. Check the endpoint URL and API type"),
    ;

    companion object {
        
        fun of(e: Throwable): ListFailure = when ((e as? ModelError.Proxy)?.failure) {
            ProxyFailure.Unreachable -> ProxyUnreachable
            ProxyFailure.AuthFailed -> ProxyAuth
            null -> Network
        }
    }
}

sealed interface ModelListResult {
    
    data class Ok(val models: List<ListedModel>, val fromCatalog: Boolean = false) : ModelListResult
    data class Failed(val reason: ListFailure, val detail: String = "") : ModelListResult {
        val message: String get() = if (detail.isEmpty()) reason.text else "${reason.text}($detail)"
    }
}

class ModelCatalog(private val http: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun openAiCompat(baseUrl: String, apiKey: String?, headers: Map<String, String> = emptyMap()): ModelListResult = run {
        if (isCloudflareWorkersAi(baseUrl)) {
            val cfResult = cloudflareWorkersAi(baseUrl, apiKey, headers)
            if (cfResult is ModelListResult.Ok && cfResult.models.isNotEmpty()) {
                return@run cfResult
            }
        }
        val url = endpoint(baseUrl, "/models") ?: return@run badUrl()
        val req = buildRequest {
            Request.Builder().url(url).get().withHeaders(headers)
                .apply { if (!apiKey.isNullOrEmpty()) headerOrReject("Authorization", "Bearer $apiKey") }.build()
        } ?: return@run illegalKey()
        val root = fetch(req).getOrElse { return@run it.asFailure() }
        val data = (root["data"] ?: root["models"]) as? JsonArray ?: return@run ModelListResult.Failed(ListFailure.BadResponse)
        ModelListResult.Ok(data.mapNotNull { (it as? JsonObject)?.let(::openAiModel) }.distinctBy { it.id })
    }

    suspend fun anthropic(baseUrl: String, apiKey: String, headers: Map<String, String> = emptyMap()): ModelListResult = run {
        val base = endpoint(baseUrl.trim().trimEnd('/').removeSuffix("/v1"), "/v1/models") ?: return@run badUrl()
        val all = mutableListOf<ListedModel>()
        var after: String? = null
        var limit = true
        repeat(MAX_PAGES) {
            val url = base.newBuilder().apply { if (limit) addQueryParameter("limit", "1000") }
                .apply { if (after != null) addQueryParameter("after_id", after) }.build()
            val req = buildRequest {
                Request.Builder().url(url).get().withHeaders(headers)
                    .headerOrReject("x-api-key", apiKey).header("anthropic-version", "2023-06-01").build()
            } ?: return@run illegalKey()
            var page = fetch(req)
            if (after == null && page.isBadRequest()) {
                limit = false
                page = fetch(req.newBuilder().url(url.newBuilder().removeAllQueryParameters("limit").build()).build())
                if (page.isBadRequest()) return@run ModelListResult.Failed(ListFailure.NotSupported, page.exceptionOrNull()!!.asFailure().detail)
            }
            val root = page.getOrElse { return@run it.asFailure() }
            val data = root["data"] as? JsonArray ?: return@run ModelListResult.Failed(ListFailure.BadResponse)
            all += data.mapNotNull { (it as? JsonObject)?.let(::anthropicModel) }
            after = root.str("last_id")
            if (root.bool("has_more") != true || after == null) return@run ModelListResult.Ok(all.distinctBy { it.id })
        }
        ModelListResult.Ok(all.distinctBy { it.id })
    }

    suspend fun gemini(baseUrl: String, apiKey: String, headers: Map<String, String> = emptyMap()): ModelListResult = run {
        val base = endpoint(baseUrl.trim().trimEnd('/').removeSuffix("/v1beta"), "/v1beta/models") ?: return@run badUrl()
        val all = mutableListOf<ListedModel>()
        var token: String? = null
        repeat(MAX_PAGES) {
            val url = base.newBuilder().addQueryParameter("pageSize", "1000")
                .apply { if (token != null) addQueryParameter("pageToken", token) }.build()
            val req = buildRequest {
                Request.Builder().url(url).get().withHeaders(headers).headerOrReject("x-goog-api-key", apiKey).build()
            } ?: return@run illegalKey()
            val root = fetch(req).getOrElse { return@run it.asFailure() }
            val data = root["models"] as? JsonArray ?: JsonArray(emptyList())
            all += data.mapNotNull { (it as? JsonObject)?.let(::geminiModel) }
            token = root.str("nextPageToken")?.takeIf { it.isNotEmpty() }
            if (token == null) return@run ModelListResult.Ok(all.distinctBy { it.id })
        }
        ModelListResult.Ok(all.distinctBy { it.id })
    }

    private fun openAiModel(o: JsonObject): ListedModel? {
        o.str("visibility")?.let { if (it != "list") return null }
        val id = (o.str("id") ?: o.str("slug"))?.takeIf { it.isNotBlank() } ?: return null
        val arch = o["architecture"] as? JsonObject
        val inputs = (arch?.get("input_modalities") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val modality = arch?.str("modality")?.substringBefore("->")
        val outputs = ((arch?.get("output_modalities") ?: o.obj("modalities")?.get("output")) as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?: arch?.str("modality")?.takeIf { "->" in it }?.substringAfter("->")?.split('+')
        val params = (o["supported_parameters"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val caps = o["capabilities"] as? JsonObject
        val modalIn = ((o.obj("modalities")?.get("input") ?: o["input_modalities"]) as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val reasoningLevels = (o["supported_reasoning_levels"] ?: caps?.obj("reasoning")?.get("effort")
            ?: o.obj("effort")?.get("supported_levels")) as? JsonArray
        val efforts = reasoningLevels?.mapNotNull { level ->
            (((level as? JsonObject)?.get("effort") ?: level) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                ?.trim()?.takeIf { it.isNotEmpty() }
        }?.distinct()
        val api = o.obj("api")
        val protocols = (o["supported_endpoints"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let(ModelProtocol::ofPath) }
            ?.distinct()
            ?.takeIf { it.isNotEmpty() }
        val endpoint = api?.let { a ->
            ModelProtocol.entries.firstNotNullOfOrNull { p ->
                val e = a.obj(p.wire) ?: return@firstNotNullOfOrNull null
                val url = e.str("base_url")?.takeIf { it.isNotBlank() } ?: return@firstNotNullOfOrNull null
                ModelEndpoint(p, url, e.obj("compatibility")?.str("reasoning_field"))
            }
        }
        return ListedModel(
            id = id,
            displayName = (o.str("name") ?: o.str("display_name")).orEmpty(),
            toolCalls = params?.let { "tools" in it } ?: caps?.obj("tools")?.bool("supported")
                ?: caps?.bool("function_calling") ?: caps?.bool("tool_calls"),
            vision = inputs?.let { "image" in it } ?: modalIn?.let { m -> m.any { it == "image" || it.startsWith("image/") } }
                ?: modality?.let { "image" in it } ?: o.bool("supports_image_in") ?: caps?.bool("vision"),
            contextTokens = o.int("context_length") ?: o.int("context_window") ?: o.int("max_context_length")
                ?: o.obj("limit")?.int("context"),
            reasoning = params?.let { "reasoning" in it || "include_reasoning" in it } ?: caps?.obj("reasoning")?.bool("supported")
                ?: o.bool("supports_reasoning") ?: reasoningLevels?.let { it.isNotEmpty() },
            endpoint = endpoint,
            reasoningEfforts = efforts,
            unsupportedApis = if (endpoint == null) api?.keys?.toList().orEmpty() else emptyList(),
            protocols = protocols,
            chat = when (o.str("type")?.lowercase()) {
                in CHAT_TYPES -> true
                in NON_CHAT_TYPES -> false
                else -> outputs?.takeIf { "text" !in it }?.let { false }
            },
        )
    }

    private fun anthropicModel(o: JsonObject): ListedModel? {
        val id = o.str("id")?.takeIf { it.isNotBlank() } ?: return null
        val caps = o["capabilities"] as? JsonObject
        val thinking = caps?.obj("thinking")
        val types = thinking?.obj("types")?.supportedKeys()
        return ListedModel(
            id = id,
            displayName = o.str("display_name").orEmpty(),
            vision = (caps?.get("image_input") as? JsonObject)?.bool("supported"),
            contextTokens = o.int("max_input_tokens"),
            reasoning = thinking?.bool("supported"),
            reasoningEfforts = types?.let { anthropicEfforts(caps?.obj("effort"), it) },
            thinkingTypes = types,
        )
    }

    
    private fun anthropicEfforts(effort: JsonObject?, types: List<String>): List<String> {
        val levels = effort?.takeIf { it.bool("supported") == true }?.supportedKeys().orEmpty()
            .sortedBy { EFFORT_ORDER.indexOf(it).takeIf { i -> i >= 0 } ?: EFFORT_ORDER.size }
        if ("adaptive" !in types || levels.isEmpty()) return emptyList()
        return listOfNotNull("none".takeIf { "disabled" in types }) + levels
    }

    
    private fun JsonObject.supportedKeys(): List<String> = keys.filter { (this[it] as? JsonObject)?.bool("supported") == true }

    private fun geminiModel(o: JsonObject): ListedModel? {
        val id = o.str("name")?.removePrefix("models/")?.takeIf { it.isNotBlank() } ?: return null
        val methods = (o["supportedGenerationMethods"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        if (methods != null && "generateContent" !in methods) return null
        return ListedModel(
            id = id,
            displayName = o.str("displayName").orEmpty(),
            contextTokens = o.int("inputTokenLimit"),
            reasoning = o.bool("thinking"),
        )
    }

    private fun isCloudflareWorkersAi(baseUrl: String): Boolean {
        val trimmed = baseUrl.trim()
        return trimmed.contains("/accounts/", ignoreCase = true) &&
            (trimmed.contains("api.cloudflare.com", ignoreCase = true) || trimmed.contains("/ai", ignoreCase = true))
    }

    private suspend fun cloudflareWorkersAi(baseUrl: String, apiKey: String?, headers: Map<String, String>): ModelListResult = run {
        val trimmed = baseUrl.trim().trimEnd('/')
        val searchUrl = trimmed.removeSuffix("/v1").trimEnd('/') + "/models/search?task=Text%20Generation"
        val url = searchUrl.toHttpUrlOrNull() ?: return@run badUrl()
        val req = buildRequest {
            Request.Builder().url(url).get().withHeaders(headers)
                .apply { if (!apiKey.isNullOrEmpty()) headerOrReject("Authorization", "Bearer $apiKey") }.build()
        } ?: return@run illegalKey()
        val root = fetch(req).getOrElse { return@run it.asFailure() }
        val result = root["result"] as? JsonArray ?: return@run ModelListResult.Failed(ListFailure.BadResponse)
        val models = result.mapNotNull { (it as? JsonObject)?.let(::cloudflareModel) }
            .sortedWith(compareByDescending<ListedModel> { it.toolCalls == true }.thenBy { it.id })
            .distinctBy { it.id }
        ModelListResult.Ok(models)
    }

    private fun cloudflareModel(o: JsonObject): ListedModel? {
        val id = (o.str("name") ?: o.str("id"))?.takeIf { it.isNotBlank() } ?: return null
        val props = (o["properties"] as? JsonArray)?.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val pid = obj.str("property_id") ?: return@mapNotNull null
            pid to obj["value"]
        }?.toMap().orEmpty()

        if (props.containsKey("planned_deprecation_date")) return null

        fun propStr(pid: String): String? = (props[pid] as? JsonPrimitive)?.contentOrNull
        fun propBool(pid: String): Boolean? = propStr(pid)?.toBooleanStrictOrNull()

        val context = propStr("context_window")?.toIntOrNull()
        val tools = propBool("function_calling")
        val vision = propBool("vision")
        val reasoning = propBool("reasoning")

        val efforts = (props["reasoning_effort"] as? JsonObject)?.obj("value")?.let { effortObj ->
            (effortObj["supported_efforts"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        }

        return ListedModel(
            id = id,
            displayName = id.removePrefix("@cf/"),
            toolCalls = tools,
            vision = vision,
            contextTokens = context,
            reasoning = reasoning,
            reasoningEfforts = efforts,
            chat = true,
        )
    }

    private class Failure(val result: ModelListResult.Failed) : Exception(result.message)

    
    private fun Result<JsonObject>.isBadRequest(): Boolean = (exceptionOrNull() as? Failure)?.result?.let {
        it.reason == ListFailure.BadResponse && (it.detail == "HTTP 400" || it.detail.startsWith("HTTP 400:"))
    } == true

    private fun Throwable.asFailure(): ModelListResult.Failed =
        (this as? Failure)?.result ?: ModelListResult.Failed(ListFailure.Network)

    private suspend fun fetch(req: Request): Result<JsonObject> {
        val raw = try {
            HttpSupport.execute(http, req)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.failure(Failure(ModelListResult.Failed(ListFailure.of(e))))
        }
        if (raw.status !in 200..299) return Result.failure(Failure(failureFor(raw.status, raw.body)))
        val root = json.jsonObjectOrNull(raw.body)
            ?: return Result.failure(Failure(ModelListResult.Failed(ListFailure.BadResponse)))
        return Result.success(root)
    }

    private fun failureFor(status: Int, body: String): ModelListResult.Failed = when {
        status == 401 -> ModelListResult.Failed(ListFailure.Auth)
        status == 402 || body.contains("insufficient_quota") -> ModelListResult.Failed(ListFailure.Quota)
        ModelHttp.isGeminiInvalidKey(status, body) -> ModelListResult.Failed(ListFailure.Auth)
        status == 429 -> ModelListResult.Failed(ListFailure.RateLimited)
        status == 404 || status == 405 || status == 501 -> ModelListResult.Failed(ListFailure.NotSupported)
        status in 500..599 -> ModelListResult.Failed(ListFailure.Server, "HTTP $status")
        status == 403 -> ModelListResult.Failed(ListFailure.Auth)
        else -> ModelListResult.Failed(
            ListFailure.BadResponse,
            "HTTP $status" + ModelAccessErrors.jsonDetail(body).let { if (it.isEmpty()) "" else ": $it" },
        )
    }

    private fun badUrl() = ModelListResult.Failed(ListFailure.BadUrl)

    private fun illegalKey() = ModelListResult.Failed(ListFailure.IllegalKey)

    
    private fun buildRequest(build: () -> Request): Request? = try {
        build()
    } catch (e: ModelError.IllegalHeader) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }

    private fun endpoint(baseUrl: String, path: String) = (baseUrl.trim().trimEnd('/') + path).toHttpUrlOrNull()

    private fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject
    private fun JsonObject.bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }

    private companion object {
        
        const val MAX_PAGES = 10
        
        val EFFORT_ORDER = listOf("low", "medium", "high", "xhigh", "max")
        
        val CHAT_TYPES = setOf("chat", "llm", "language", "text", "vlm", "code")
        val NON_CHAT_TYPES = setOf(
            "embedding", "embeddings", "rerank", "reranker", "image", "images", "video", "audio", "tts", "stt", "asr",
            "speech", "transcription", "moderation",
        )
    }
}
