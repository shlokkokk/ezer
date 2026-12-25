package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.str
import com.shlok.ezer.core.model.ListFailure
import com.shlok.ezer.core.model.ListedModel
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelListResult
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** Asks a service which models it has. Never throws for an answer or a line that is wrong: the result says what happened. */
class ModelCatalog internal constructor(private val http: OkHttpClient, private val outside: Outside) {
    constructor(http: OkHttpClient) : this(http, Outside())

    suspend fun openAiCompat(baseUrl: String, apiKey: String?, headers: Map<String, String> = emptyMap()): ModelListResult = listing(baseUrl, "") { base ->
        val service = Service(apiKey, headers) { checkedHeader("Authorization", "Bearer $it") }
        fun one(root: JsonObject, name: String, reader: ListedModels) = Page((root[name] as? JsonArray)?.models(reader), null)
        val search = searchOf(base)
        val found = if (search == null) null else service.tryOrNull { one(service.ask(search), "result", ListedModels.Cloudflare).models }
        found ?: service.ask(base.newBuilder().addPathSegment("models").build()).let { root ->
            val reader = ListedModels.OpenAi(base)
            one(root, "data", reader).models ?: one(root, "models", reader).models ?: unreadable()
        }
    }

    suspend fun anthropic(baseUrl: String, apiKey: String, headers: Map<String, String> = emptyMap()): ModelListResult = listing(baseUrl, "/v1") { base ->
        val service = Service(apiKey, mapOf("anthropic-version" to "2023-06-01") + headers) { checkedHeader("x-api-key", it) }
        var limit = true
        service.pages { after ->
            fun url() = base.newBuilder().addPathSegments("v1/models").apply { if (limit) addQueryParameter("limit", "1000"); after?.let { addQueryParameter("after_id", it) } }.build()
            val root = try { service.ask(url()) } catch (e: Unlisted) {
                if (e.status != 400) throw e
                if (!limit) throw Unlisted(400, ListFailure.NotSupported, e.detail)
                // Services that only imitate this one may not know the limit.
                limit = false
                try { service.ask(url()) } catch (e: Unlisted) { throw if (e.status == 400) Unlisted(400, ListFailure.NotSupported, e.detail) else e }
            }
            val more = (root["has_more"] as? JsonPrimitive)?.booleanOrNull == true
            Page((root["data"] as? JsonArray)?.models(ListedModels.Anthropic), root.str("last_id")?.takeIf { more })
        }
    }

    suspend fun gemini(baseUrl: String, apiKey: String, headers: Map<String, String> = emptyMap()): ModelListResult = listing(baseUrl, "/v1beta") { base ->
        val service = Service(apiKey, headers) { checkedHeader("x-goog-api-key", it) }
        service.pages { token ->
            val url = base.newBuilder().addPathSegments("v1beta/models").addQueryParameter("pageSize", "1000").apply { token?.let { addQueryParameter("pageToken", it) } }.build()
            val root = service.ask(url)
            // Google leaves out lists that are empty.
            Page((root["models"] as? JsonArray).orEmpty().models(ListedModels.Gemini), root.str("nextPageToken"))
        }
    }

    private class Page(val models: List<ListedModel>?, val next: String?)

    /** An answer that is no list. */
    private class Unlisted(val status: Int, val reason: ListFailure, val detail: String = "") : Exception()

    private fun unreadable(): Nothing = throw Unlisted(200, ListFailure.BadResponse)

    /** [version] is the end of an address that people often copy along and that is added again here. */
    private suspend fun listing(baseUrl: String, version: String, load: suspend (HttpUrl) -> List<ListedModel>): ModelListResult {
        val base = baseUrl.trim().trimEnd('/').removeSuffix(version).toHttpUrlOrNull() ?: return ModelListResult.Failed(ListFailure.BadUrl)
        return try {
            ModelListResult.Ok(load(base.newBuilder().query(null).fragment(null).build()).distinctBy { it.id })
        } catch (e: Unlisted) {
            ModelListResult.Failed(e.reason, e.detail)
        } catch (e: ModelError.IllegalHeader) {
            ModelListResult.Failed(ListFailure.IllegalKey)
        } catch (e: ModelError) {
            ModelListResult.Failed(ListFailure.of(e))
        }
    }

    private inner class Service(private val key: String?, headers: Map<String, String>, login: Request.Builder.(String) -> Unit) {
        private val line = MediaLine(http, headers, ServiceErrors(""), outside, login)

        suspend fun ask(url: HttpUrl): JsonObject {
            val ask = MediaLine.Ask(url, maxBytes = MAX_BYTES)
            return line.send(ask, key, ::failure) { response, _ -> response.rootUpTo(ask.maxBytes) } ?: unreadable()
        }

        suspend fun <T> tryOrNull(run: suspend () -> T): T? = try { run() } catch (e: Unlisted) { null }

        /** At most [MAX_PAGES], and never the same page twice. */
        suspend fun pages(load: suspend (after: String?) -> Page): List<ListedModel> {
            val all = mutableListOf<ListedModel>()
            val seen = mutableSetOf<String?>(null)
            var next: String? = null
            do {
                val page = load(next)
                all += page.models ?: unreadable()
                next = page.next
            } while (!next.isNullOrEmpty() && seen.add(next) && seen.size <= MAX_PAGES)
            return all
        }

        private fun failure(refused: Refused): Exception {
            val status = refused.status
            return when {
                status == 407 -> Unlisted(status, ListFailure.ProxyAuth)
                status == 401 -> Unlisted(status, ListFailure.Auth)
                refused.error is ModelError.QuotaExceeded -> Unlisted(status, ListFailure.Quota)
                status == 403 -> Unlisted(status, ListFailure.Auth)
                status == 429 -> Unlisted(status, ListFailure.RateLimited)
                status in NO_LIST -> Unlisted(status, ListFailure.NotSupported)
                status >= 500 -> Unlisted(status, ListFailure.Server, "HTTP $status")
                else -> Unlisted(status, ListFailure.BadResponse, listOf("HTTP $status", refused.text.detail).filter { it.isNotBlank() }.joinToString(": "))
            }
        }
    }

    private companion object {
        const val MAX_PAGES = 10
        const val MAX_BYTES = 32L * 1024 * 1024
        val NO_LIST = setOf(404, 405, 501)
        val CLOUDFLARE = Regex("/client/v4/accounts/[^/]+/ai(?=/|$)")

        fun List<JsonElement>.models(reader: ListedModels): List<ListedModel> = filterIsInstance<JsonObject>().mapNotNull(reader::read)

        /** Cloudflare has its own list, which says more. */
        fun searchOf(base: HttpUrl): HttpUrl? {
            if (base.host != "api.cloudflare.com") return null
            val root = CLOUDFLARE.matchAt(base.encodedPath, 0)?.value ?: return null
            return base.newBuilder().encodedPath("$root/models/search").addQueryParameter("task", "Text Generation").build()
        }
    }
}
