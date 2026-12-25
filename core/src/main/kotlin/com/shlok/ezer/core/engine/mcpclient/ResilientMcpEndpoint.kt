package com.shlok.ezer.core.engine.mcpclient

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject

/**
 * Replaces a link that is gone. A request goes out a second time only after [McpSessionLostException], which means that the
 * server did not act on it. What the server offers stays as it was at the start, a task must not see its tools change.
 */
class ResilientMcpEndpoint(first: McpRpcEndpoint, private val reconnect: suspend () -> McpRpcEndpoint) : McpCaller() {
    private val renewing = Mutex()
    private val state = Any()
    private var link: McpRpcEndpoint = first
    private var closed = false
    private val toolList = first.tools().toList()
    private val resourceList = first.resources().toList()
    private val promptList = first.prompts().toList()

    override val serverId: String = first.serverId
    override val serverName: String? = first.serverName
    override val instructions: String? = first.instructions
    /** A broken link is no reason to give up: the next call replaces it. */
    override val alive: Boolean get() = synchronized(state) { !closed }

    override fun tools() = toolList
    override fun resources() = resourceList
    override fun prompts() = promptList

    override suspend fun rpc(method: String, params: JsonObject): JsonObject {
        val now = current()
        val link = if (now.alive) now else replace(now)
        return try {
            link.rpc(method, params)
        } catch (e: McpSessionLostException) {
            replace(link).rpc(method, params)
        }
    }

    private fun current(): McpRpcEndpoint = synchronized(state) {
        if (closed) throw McpClientException("MCP server request failed: the connection is closed")
        link
    }

    /** All who find the same link gone wait for one new one. */
    private suspend fun replace(gone: McpRpcEndpoint): McpRpcEndpoint = renewing.withLock {
        val now = current()
        if (now !== gone && now.alive) return now
        val fresh = try {
            reconnect()
        } catch (e: Exception) {
            if (e.isCancel()) throw e
            throw McpClientException("MCP server reconnect failed: ${e.message.orEmpty().ifBlank { e.javaClass.simpleName }}", e)
        }
        val kept = synchronized(state) { (!closed).also { if (it) link = fresh } }
        // A close that came meanwhile has seen only the old link.
        (if (kept) now else fresh).quietly()
        if (!kept) current()
        fresh
    }

    override fun close() {
        val last = synchronized(state) {
            if (closed) return
            closed = true
            link
        }
        last.quietly()
    }

    private fun McpRpcEndpoint.quietly() = try {
        close()
    } catch (e: Exception) {
        // It was given up anyway.
    }
}
