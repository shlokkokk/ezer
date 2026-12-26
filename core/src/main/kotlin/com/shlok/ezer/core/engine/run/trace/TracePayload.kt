package com.shlok.ezer.core.engine.run.trace

import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.model.InferenceProtocol
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.security.MessageDigest

internal data class RequestBlock(
    val path: String,
    val digest: String,
    val text: String,
    val truncation: String?,
)

internal data class CapturedReply(
    val text: String,
    val truncation: String?,
)

object TracePayload {
    const val MAX_BLOCK: Int = 32_768
    private const val MASK: String = "[redacted]"
    private const val MAX_DEPTH: Int = 32

    private val HIDDEN_TYPES: Set<String> = setOf(
        "thinking",
        "redacted_thinking",
        "reasoning",
        "thought",
    )

    private val HIDDEN_FIELDS: Set<String> = setOf(
        "thinking",
        "reasoning",
        "reasoning_content",
        "reasoningcontent",
        "signature",
        "opaque",
        "thought_signature",
        "thoughtsignature",
        "encrypted_content",
        "encryptedcontent",
        "api_key",
        "authorization",
        "x-api-key",
        "password",
        "secret",
        "token",
        "access_token",
        "refresh_token",
        "client_secret",
    )

    private val DATA_URI = Regex("""data:[a-zA-Z0-9/+.-]+;base64,[A-Za-z0-9+/=_-]+""")
    private val USER_INFO = Regex("""(https?://)([^:@/\s]+):([^@/\s]+)@""")
    private val URL_QUERY_SECRET = Regex("""(?i)([?&](?:api_?key|key|token|secret|password|sig|signature|auth)=)([^&\s"']+)""")
    private val HEADER_SECRET = Regex("""(?i)(authorization|x-api-key|cookie|set-cookie|proxy-authorization)(\s*:\s*)([^\r\n]+)""")
    private val ASSIGNMENT = Regex("""(?i)\b(api_?key|password|passwd|secret|token|client_?secret|access_?token|refresh_?token)(\s*[:=]\s*)(["']?)([^\s"',;]+)\3""")

    fun label(name: String): String = name.lowercase().replace(Regex("""[^a-z0-9_.-]"""), "_")

    internal fun blocks(
        payload: JsonObject,
        messages: List<Message>,
        verb: (String) -> Verb?,
        protocol: InferenceProtocol,
    ): List<RequestBlock> {
        val images = messages.flatMap { it.parts }.filterIsInstance<Part.Image>().iterator()
        val view = View(images, verb)
        val out = ArrayList<RequestBlock>()
        for ((key, value) in payload) {
            val cleaned = if (view.reasonFor(key) != null) JsonPrimitive(MASK) else view.clean(value, depth = 0)
            val raw = cleaned.toString()
            val (text, trunc) = clip(raw)
            out.add(RequestBlock(path = key, digest = sha256(text), text = text, truncation = trunc ?: view.truncation))
            view.truncation = null
        }
        return out
    }

    internal fun reply(reply: ModelReply, verb: (String) -> Verb?): CapturedReply {
        val arr = buildJsonArray {
            for (part in reply.parts) {
                when (part) {
                    is Part.Text -> add(JsonPrimitive(scrub(part.text)))
                    is Part.Thinking -> add(JsonPrimitive(MASK))
                    is Part.ToolCall -> add(
                        buildJsonObject {
                            put("type", "tool_call")
                            put("id", part.id)
                            put("name", part.name)
                            put("arguments", Redactor.args(verb(part.name), part.argsJson, secret = false))
                        },
                    )
                    is Part.Image -> add(JsonPrimitive("[image]"))
                    is Part.ToolResult -> add(
                        buildJsonObject {
                            put("type", "tool_result")
                            put("tool_call_id", part.callId)
                            put("content", scrub(part.content))
                        },
                    )
                    else -> add(JsonPrimitive(MASK))
                }
            }
        }
        val (text, trunc) = clip(arr.toString())
        return CapturedReply(text, trunc)
    }

    internal fun errorBody(body: String): CapturedReply {
        val (text, trunc) = clip(scrub(body))
        return CapturedReply(text, trunc)
    }

    internal fun scrub(s: String): String {
        if (s.isEmpty()) return s
        var out = Redactor.text(s)
        out = DATA_URI.replace(out, "[data-uri-redacted]")
        out = USER_INFO.replace(out) { m -> "${m.groupValues[1]}$MASK:$MASK@" }
        out = URL_QUERY_SECRET.replace(out) { m -> "${m.groupValues[1]}$MASK" }
        out = HEADER_SECRET.replace(out) { m -> "${m.groupValues[1]}${m.groupValues[2]}$MASK" }
        out = ASSIGNMENT.replace(out) { m -> "${m.groupValues[1]}${m.groupValues[2]}${m.groupValues[3]}$MASK${m.groupValues[3]}" }
        return out
    }

    private fun clip(s: String): Pair<String, String?> {
        if (s.length <= MAX_BLOCK) return s to null
        var cut = MAX_BLOCK
        if (Character.isHighSurrogate(s[cut - 1]) && Character.isLowSurrogate(s[cut])) {
            cut--
        }
        return s.substring(0, cut) to "clipped:${s.length}"
    }

    internal fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    internal class View(
        private val images: Iterator<Part.Image>,
        private val verb: (String) -> Verb?,
    ) {
        var truncation: String? = null

        fun reasonFor(field: String): String? =
            if (field.lowercase() in HIDDEN_FIELDS) "hidden_field" else null

        fun clean(element: JsonElement, depth: Int = 0): JsonElement {
            if (depth >= MAX_DEPTH) {
                truncation = "max_depth"
                return JsonPrimitive("[depth-limit]")
            }
            return when (element) {
                is JsonPrimitive -> {
                    if (element.isString) JsonPrimitive(scrub(element.content)) else element
                }
                is JsonArray -> JsonArray(element.map { clean(it, depth + 1) })
                is JsonObject -> {
                    val type = (element["type"] as? JsonPrimitive)?.contentOrNull?.lowercase()
                    if (type != null && type in HIDDEN_TYPES) {
                        return buildJsonObject {
                            put("type", type)
                            put("content", MASK)
                        }
                    }
                    if (type == "image" || type == "image_url" || element.containsKey("inlineData")) {
                        if (images.hasNext()) images.next()
                        return JsonPrimitive("[image]")
                    }
                    buildJsonObject {
                        for ((k, v) in element) {
                            val lower = k.lowercase()
                            if (lower in HIDDEN_FIELDS || Redactor.secretName(k)) {
                                put(k, MASK)
                            } else {
                                put(k, clean(v, depth + 1))
                            }
                        }
                    }
                }
            }
        }
    }
}
