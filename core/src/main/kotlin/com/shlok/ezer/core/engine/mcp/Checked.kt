package com.shlok.ezer.core.engine.mcp

import com.shlok.ezer.core.engine.remote.HttpRequest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A request that follows the rules of its protocol version. */
internal class Checked(val id: JsonPrimitive, val method: String, val params: JsonObject, val modern: Boolean, val clientName: String?) {
    companion object {
        fun of(req: HttpRequest, message: RpcMessage.Request): Checked {
            val params = when (val p = message.params) {
                null, is JsonNull -> JsonObject(emptyMap())
                is JsonObject -> p
                else -> throw RpcProblem(400, Protocol.INVALID_PARAMS, "params must be an object")
            }
            val meta = params["_meta"] as? JsonObject
            val stated = meta?.get(Protocol.META_VERSION)
            val header = req.header(Protocol.VERSION_HEADER)?.trim()
            val method = message.method
            if (method == Protocol.INITIALIZE) return Checked(message.id, method, params, false, nameIn(params["clientInfo"]))
            if (stated == null) {
                checkOlder(header)
                return Checked(message.id, method, params, false, null)
            }
            val version = stated.text()
            if (version in Protocol.OLDER) {
                if (header != null && header != version) throw mismatch(Protocol.VERSION_HEADER)
                return Checked(message.id, method, params, false, nameIn(meta[Protocol.META_CLIENT]))
            }
            checkModern(req, message.method, params, meta, header, version)
            return Checked(message.id, method, params, true, nameIn(meta[Protocol.META_CLIENT]))
        }

        private fun checkOlder(header: String?) {
            if (header == null || header in Protocol.OLDER) return
            if (header == Protocol.MODERN)
                throw RpcProblem(400, Protocol.INVALID_PARAMS, "Missing _meta.${Protocol.META_VERSION}")
            throw unsupported(header)
        }

        private fun checkModern(req: HttpRequest, method: String, params: JsonObject, meta: JsonObject, header: String?, version: String?) {
            if (header == null || header != version) throw mismatch(Protocol.VERSION_HEADER)
            if (version != Protocol.MODERN) throw unsupported(version)
            if (req.header(Protocol.METHOD_HEADER)?.trim() != method) throw mismatch(Protocol.METHOD_HEADER)
            if (method == Protocol.CALL_TOOL) {
                val name = req.header(Protocol.NAME_HEADER)?.trim()?.let(Protocol::decodeHeader)
                if (name == null || name != params["name"].text()) throw mismatch(Protocol.NAME_HEADER)
            }
            if (meta[Protocol.META_CAPABILITIES] !is JsonObject)
                throw RpcProblem(400, Protocol.INVALID_PARAMS, "Missing _meta.${Protocol.META_CAPABILITIES}")
        }

        private fun mismatch(header: String) =
            RpcProblem(400, Protocol.HEADER_MISMATCH, "Header $header is missing or does not match the message")

        private fun unsupported(asked: String) = RpcProblem(400, Protocol.UNSUPPORTED_VERSION, "Unsupported protocol version",
            data = buildJsonObject {
                put("supported", JsonArray(Protocol.SUPPORTED.map(::JsonPrimitive)))
                put("requested", quoted(asked))
            })

        private fun nameIn(info: Any?): String? =
            ((info as? JsonObject)?.given("name") as? JsonPrimitive)?.let { ClientNames.clean(it.content) }
    }
}
