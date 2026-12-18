package com.shlok.ezer.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

object ModelFacts {
    private data class Fact(val context: Int?, val vision: Boolean?, val tools: Boolean?, val reasoning: Boolean?, val output: Int?)

    private val byProvider: Map<String, Map<String, Fact>> by lazy {
        val text = ModelFacts::class.java.getResourceAsStream("/models/catalog.json")?.use { it.readBytes().decodeToString() }
            ?: return@lazy emptyMap()
        val providers = Json.parseToJsonElement(text).jsonObject["providers"]?.jsonObject ?: return@lazy emptyMap()
        providers.mapKeys { normalize(it.key) }.mapValues { (_, models) ->
            models.jsonObject.mapValues { (_, f) ->
                val o = f as JsonObject
                Fact(o["c"]?.jsonPrimitive?.intOrNull, o["v"]?.jsonPrimitive?.booleanOrNull,
                    o["t"]?.jsonPrimitive?.booleanOrNull, o["r"]?.jsonPrimitive?.booleanOrNull,
                    o["o"]?.jsonPrimitive?.intOrNull?.takeIf { it > 0 })
            }
        }
    }

    private fun normalize(url: String) = url.trim().trimEnd('/').lowercase()

    
    private fun lookup(baseUrl: String, id: String): Fact? {
        val models = byProvider[normalize(baseUrl)] ?: return null
        val key = id.lowercase()
        return models[key] ?: models[key.substringAfterLast('/')]
    }

    
    fun outputTokens(baseUrl: String, id: String): Int? = lookup(baseUrl, id)?.output

    
    fun listed(baseUrl: String): List<ListedModel>? =
        byProvider[normalize(baseUrl)]?.map { (id, f) ->
            ListedModel(id, contextTokens = f.context, vision = f.vision, toolCalls = f.tools, reasoning = f.reasoning)
        }?.takeIf { it.isNotEmpty() }

    fun fill(baseUrl: String, m: ListedModel): ListedModel {
        val f = lookup(baseUrl, m.id) ?: return m
        return m.copy(
            contextTokens = m.contextTokens ?: f.context,
            vision = m.vision ?: f.vision,
            toolCalls = m.toolCalls ?: f.tools,
            reasoning = m.reasoning ?: f.reasoning,
        )
    }
}
