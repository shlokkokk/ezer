package com.shlok.ezer.core.engine.record

import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.PromptCaching
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.screen.observation.ReadTag
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest
import java.util.Base64

/** How the fixed texts of a request, the system text and the tool descriptions, are kept. */
enum class PromptDetail {
    Full,

    /** Only length and hash: small files, and a change is still noticed. A replay cannot show what changed, and nothing personal in it can be cleaned. */
    Mark,
}

internal val LENIENT = Json { ignoreUnknownKeys = true }

/** Pictures are never written down, only their hash and size. A replay gets a stand-in with the same mark. */
internal object Pictures {
    private const val STAND_IN = "recorded picture "

    fun mark(bytes: ByteArray): JsonObject {
        val known = if (bytes.size < 200) bytes.toString(Charsets.UTF_8).takeIf { it.startsWith(STAND_IN) }?.removePrefix(STAND_IN)?.split(' ') else null
        return mark(known?.first() ?: sha(bytes), known?.last()?.toIntOrNull() ?: bytes.size)
    }

    fun mark(base64: String): JsonObject =
        mark(try { Base64.getDecoder().decode(base64) } catch (e: IllegalArgumentException) { base64.toByteArray() })

    private fun mark(sha: String, bytes: Int) = buildJsonObject { put("sha", sha); put("bytes", bytes) }

    fun standIn(mark: JsonObject): ByteArray = "$STAND_IN${mark.str("sha")} ${mark.int("bytes")}".toByteArray()

    fun sha(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).take(8).joinToString("") { "%02x".format(it) }
}

internal object MessageJson {
    fun request(system: String, messages: List<Message>, tools: List<ToolSpec>, detail: PromptDetail) = FullRequest(
        if (detail == PromptDetail.Full) JsonPrimitive(system) else mark(system),
        JsonArray(tools.map { t ->
            if (detail == PromptDetail.Full) buildJsonObject { put("name", t.name); put("description", t.description); put("schema", t.parametersJsonSchema) }
            else buildJsonObject { put("name", t.name); put("sha", Pictures.sha((t.description + "\n" + t.parametersJsonSchema).toByteArray())) }
        }),
        messages.map(::message),
    )

    private fun mark(text: String) = buildJsonObject { put("chars", text.length); put("sha", Pictures.sha(text.toByteArray())) }

    private fun message(m: Message) = buildJsonObject {
        put("role", m.role.name)
        put("author", m.author.name)
        if (m.uncached) put("uncached", true)
        put("parts", JsonArray(m.parts.map(::part)))
    }

    fun part(p: Part): JsonObject = buildJsonObject {
        when (p) {
            is Part.Text -> put("text", p.text)
            is Part.Thinking -> { put("thinking", p.text); p.opaque?.let { put("opaque", it) } }
            is Part.ToolCall -> { put("use", p.name); put("id", p.id); put("args", p.argsJson); p.opaque?.let { put("opaque", it) } }
            is Part.ToolResult -> {
                put("resultOf", p.callId); put("content", p.content)
                if (p.isError) put("error", true)
                if (p.reads.isNotEmpty()) put("reads", Json.encodeToJsonElement(ListSerializer(ReadTag.serializer()), p.reads))
            }
            is Part.Image -> {
                put("picture", Pictures.mark(p.pngBase64)); put("mime", p.mime); put("width", p.width); put("height", p.height)
                p.screenshotId?.let { put("screenshotId", it) }
            }
        }
    }

    private fun part(o: JsonObject): Part = when {
        "text" in o -> Part.Text(o.str("text").orEmpty())
        "thinking" in o -> Part.Thinking(o.str("thinking").orEmpty(), o.str("opaque"))
        "use" in o -> Part.ToolCall(o.str("id").orEmpty(), o.str("use").orEmpty(), o.str("args").orEmpty(), o.str("opaque"))
        "resultOf" in o -> Part.ToolResult(o.str("resultOf").orEmpty(), o.str("content").orEmpty(), o.bool("error") == true,
            o["reads"]?.let { LENIENT.decodeFromJsonElement(ListSerializer(ReadTag.serializer()), it) }.orEmpty())
        "picture" in o -> Part.Image(Base64.getEncoder().encodeToString(Pictures.standIn(o.obj("picture")!!)), o.str("mime") ?: "image/png",
            o.int("width") ?: 0, o.int("height") ?: 0, o.int("screenshotId"))
        else -> throw IllegalArgumentException("The recording holds a message part this reader does not know: ${o.keys}")
    }

    fun reply(r: ModelReply): Map<String, JsonElement> = buildJsonObject {
        put("parts", JsonArray(r.parts.map(::part)))
        put("stop", r.stopReason.name)
        r.usage?.let { u ->
            put("usage", buildJsonObject {
                put("input", u.inputTokens); put("output", u.outputTokens); put("cached", u.cachedInputTokens)
                put("reasoning", u.reasoningTokens); put("cacheReported", u.cacheReported)
            })
        }
    }

    fun reply(o: JsonObject) = ModelReply(
        o.list("parts").map(::part), enumValueOf<StopReason>(o.str("stop").orEmpty()),
        o.obj("usage")?.let { u ->
            Usage(u.int("input") ?: 0, u.int("output") ?: 0, u.int("cached") ?: 0, u.int("reasoning") ?: 0, u.bool("cacheReported") == true)
        },
    )

    fun capabilities(c: Capabilities) = buildJsonObject {
        put("toolCalls", c.toolCalls); put("vision", c.vision); put("contextTokens", c.contextTokens); put("reasoning", c.reasoning)
        put("groundingVerified", c.groundingVerified); put("promptCaching", c.promptCaching.wire)
        if (c.maxImages != Int.MAX_VALUE) put("maxImages", c.maxImages)
        c.compactionTriggerTokens?.let { put("compactionTriggerTokens", it) }
        c.compactionEveryRounds?.let { put("compactionEveryRounds", it) }
        c.maxOutputTokens?.let { put("maxOutputTokens", it) }
    }

    fun capabilities(o: JsonObject) = Capabilities(
        o.bool("toolCalls") == true, o.bool("vision") == true, o.int("contextTokens") ?: 0, o.bool("reasoning") == true,
        o.bool("groundingVerified") == true, PromptCaching.of(o.str("promptCaching")), o.int("maxImages") ?: Int.MAX_VALUE,
        o.int("compactionTriggerTokens"), o.int("compactionEveryRounds"), o.int("maxOutputTokens"),
    )
}
