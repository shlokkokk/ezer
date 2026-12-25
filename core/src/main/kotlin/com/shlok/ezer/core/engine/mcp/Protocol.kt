package com.shlok.ezer.core.engine.mcp

import kotlinx.serialization.json.JsonObject
import java.util.Base64

/** Names and numbers of the Model Context Protocol. */
object Protocol {
    /** Every request carries everything it needs. */
    const val MODERN = "2026-07-28"

    /** These start with `initialize`. Newest first. */
    val OLDER = listOf("2025-11-25", "2025-06-18", "2025-03-26")
    val SUPPORTED = listOf(MODERN) + OLDER

    const val VERSION_HEADER = "MCP-Protocol-Version"
    const val METHOD_HEADER = "Mcp-Method"
    const val NAME_HEADER = "Mcp-Name"

    const val META_VERSION = "io.modelcontextprotocol/protocolVersion"
    const val META_CLIENT = "io.modelcontextprotocol/clientInfo"
    const val META_CAPABILITIES = "io.modelcontextprotocol/clientCapabilities"
    const val META_SERVER = "io.modelcontextprotocol/serverInfo"

    const val PARSE_ERROR = -32700
    const val INVALID_REQUEST = -32600
    const val METHOD_NOT_FOUND = -32601
    const val INVALID_PARAMS = -32602
    const val INTERNAL_ERROR = -32603
    const val HEADER_MISMATCH = -32020
    const val UNSUPPORTED_VERSION = -32022

    const val INITIALIZE = "initialize"
    const val DISCOVER = "server/discover"
    const val PING = "ping"
    const val LIST_TOOLS = "tools/list"
    const val CALL_TOOL = "tools/call"
    const val CANCELLED = "notifications/cancelled"

    /** How long a client may keep the answers that never change while it is connected. */
    val CACHEABLE = setOf(DISCOVER, LIST_TOOLS)
    const val CACHE_MS = 300_000L

    private const val ENCODED = "=?base64?"
    private const val ENCODED_END = "?="

    /** A header value, which may be written as `=?base64?...?=`. Null when that is broken. */
    fun decodeHeader(value: String): String? {
        if (!value.startsWith(ENCODED) || !value.endsWith(ENCODED_END) || value.length < ENCODED.length + ENCODED_END.length) return value
        return try {
            String(Base64.getDecoder().decode(value.substring(ENCODED.length, value.length - ENCODED_END.length)), Charsets.UTF_8)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

/** The request itself is wrong. What goes wrong inside a tool is an ordinary answer instead. */
internal class RpcProblem(
    val status: Int, val code: Int, override val message: String,
    val data: JsonObject? = null, val headers: Map<String, String> = emptyMap(),
) : Exception(message)
