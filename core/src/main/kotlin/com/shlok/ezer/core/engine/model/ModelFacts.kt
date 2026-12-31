package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.jsonObjectOrNull
import com.shlok.ezer.core.model.ListedModel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** What is known about models when their service does not say it. Comes with the app as a file. */
object ModelFacts {
    fun outputTokens(baseUrl: String, id: String): Int? = models(baseUrl)?.obj(id)?.positive("o")

    fun listed(baseUrl: String): List<ListedModel>? = models(baseUrl)?.let { all -> all.keys.map { fill(all, ListedModel(it)) } }

    /** Only fills what [m] leaves open. */
    fun fill(baseUrl: String, m: ListedModel): ListedModel = models(baseUrl)?.let { fill(it, m) } ?: m

    private fun fill(all: JsonObject, m: ListedModel): ListedModel {
        val fact = all.obj(m.id) ?: return m
        return m.copy(
            toolCalls = m.toolCalls ?: fact.flag("t"), vision = m.vision ?: fact.flag("v"), contextTokens = m.contextTokens ?: fact.positive("c"), reasoning = m.reasoning ?: fact.flag("r"),
        )
    }

    private fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.positive(key: String) = count(key)?.takeIf { it > 0 }

    private class Service(val url: Regex, val models: JsonObject)

    private val services: List<Service> by lazy {
        val text = ModelFacts::class.java.getResourceAsStream("/models/catalog.json")?.use { it.readBytes().decodeToString() }
        val all = text?.let(Json::jsonObjectOrNull)?.obj("providers").orEmpty()
        // One address holds the account of the user, so any account fits.
        all.mapNotNull { (url, models) -> (models as? JsonObject)?.let { Service(url.trimEnd('/').split(ACCOUNT).joinToString("[^/]+", transform = Regex::escape).toRegex(), it) } }
    }

    private fun models(baseUrl: String): JsonObject? {
        // Reading it as an address makes scheme and host small and leaves the rest as it is.
        val url = (baseUrl.trim().toHttpUrlOrNull()?.toString() ?: return null).trimEnd('/')
        return services.firstOrNull { it.url.matches(url) }?.models
    }

    private const val ACCOUNT = "{account_id}"
}
