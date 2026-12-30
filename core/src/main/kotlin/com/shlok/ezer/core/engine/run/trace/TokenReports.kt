package com.shlok.ezer.core.engine.run.trace

import com.shlok.ezer.core.engine.net.jsonObjectOrNull
import com.shlok.ezer.core.engine.model.count
import com.shlok.ezer.core.engine.model.obj
import com.shlok.ezer.core.model.ModelProtocol
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** The token numbers a service named so far. A request that broke off may have named only some. */
internal class TokenReports(private val protocol: ModelProtocol) {
    @Volatile var input: Int? = null
        private set
    @Volatile var output: Int? = null
        private set
    @Volatile var cached: Int? = null
        private set

    /** One event of a stream or a whole answer. Most events are single words of the reply and are not read. */
    fun read(data: String) {
        if ("sage" !in data && "\\u" !in data) return
        val packet = Json.jsonObjectOrNull(data) ?: return
        when (protocol) {
            ModelProtocol.ChatCompletions -> packet.obj("usage")?.let(::chat)
            ModelProtocol.Responses -> (packet.obj("response")?.obj("usage") ?: packet.obj("usage"))?.let {
                put(it.count("input_tokens"), it.count("output_tokens"), it.obj("input_tokens_details")?.count("cached_tokens"))
            }
            ModelProtocol.Messages -> (packet.obj("message")?.obj("usage") ?: packet.obj("usage"))?.let {
                val fromCache = it.count("cache_read_input_tokens")
                put(it.count("input_tokens")?.plus((fromCache ?: 0) + (it.count("cache_creation_input_tokens") ?: 0)), it.count("output_tokens"), fromCache)
            }
            ModelProtocol.GenerateContent -> packet.obj("usageMetadata")?.let {
                put(it.count("promptTokenCount"), sum(it.count("candidatesTokenCount"), it.count("thoughtsTokenCount")), it.count("cachedContentTokenCount"))
            }
        }
    }

    private fun chat(usage: JsonObject) {
        val hit = usage.count("prompt_cache_hit_tokens")
        val miss = usage.count("prompt_cache_miss_tokens")
        put(
            usage.count("prompt_tokens") ?: if (hit != null && miss != null) hit + miss else null, usage.count("completion_tokens"),
            listOfNotNull(hit, usage.obj("prompt_tokens_details")?.count("cached_tokens")).maxOrNull(),
        )
    }

    private fun sum(a: Int?, b: Int?): Int? = if (a == null && b == null) null else (a ?: 0) + (b ?: 0)

    private fun put(input: Int?, output: Int?, cached: Int?) {
        this.input = input ?: this.input
        this.output = output ?: this.output
        this.cached = cached ?: this.cached
    }
}
