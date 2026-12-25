package com.shlok.ezer.core.engine.mcpclient

import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.tool.AgentTool
import java.security.MessageDigest

/**
 * Deterministic MCP tool naming matching spec A4:
 * `mcp_<server>__<tool>` sanitized to `[A-Za-z0-9_]`, max 64 chars,
 * with SHA-256 hash disambiguation on length overflow or collision.
 */
object McpToolNaming {
    const val MAX_NAME_LEN = 64
    private val INVALID_CHAR = Regex("[^A-Za-z0-9_]")

    fun assignNames(serverId: String, toolNames: List<String>): Map<String, String> {
        val cleanServer = INVALID_CHAR.replace(serverId, "_")
        val result = LinkedHashMap<String, String>()
        val used = mutableSetOf<String>()
        for (rawTool in toolNames.sorted()) {
            val cleanTool = INVALID_CHAR.replace(rawTool, "_")
            val plain = "mcp_${cleanServer}__$cleanTool"
            val chosen = if (plain.length <= MAX_NAME_LEN && used.add(plain)) {
                plain
            } else {
                disambiguate(serverId, rawTool, cleanServer.take(8), cleanTool, used)
            }
            result[rawTool] = chosen
        }
        return result
    }

    private fun disambiguate(
        serverId: String,
        rawTool: String,
        serverPrefix: String,
        cleanTool: String,
        used: MutableSet<String>,
    ): String {
        var round = 0
        while (true) {
            val hex = sha256Hex(serverId, rawTool, round)
            var hashLen = 8
            while (hashLen <= 56) {
                val hash = hex.take(hashLen)
                val head = "mcp_${serverPrefix}__"
                val avail = (MAX_NAME_LEN - head.length - 1 - hashLen).coerceAtLeast(0)
                val candidate = "$head${cleanTool.take(avail)}_$hash"
                if (used.add(candidate)) return candidate
                hashLen += 8
            }
            round++
        }
    }

    private fun sha256Hex(serverId: String, toolName: String, round: Int): String {
        val md = MessageDigest.getInstance("SHA-256")
        if (round > 0) {
            md.update(round.toString().toByteArray(Charsets.UTF_8))
            md.update(0.toByte())
        }
        md.update(serverId.toByteArray(Charsets.UTF_8))
        md.update(0.toByte())
        md.update(toolName.toByteArray(Charsets.UTF_8))
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

internal fun mcpAssemblyReason(e: Throwable): String =
    e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName

internal class McpClientCapability(
    private val connection: McpConnection,
    override val id: String,
) : Capability {
    override fun status(): CapabilityStatus = CapabilityStatus.Available

    override fun tools(): List<AgentTool> = emptyList()

    override fun sections(env: PromptEnv): List<String> {
        val raw = connection.endpoint.instructions?.trim()?.takeIf { it.isNotEmpty() } ?: return emptyList()
        val bounded = raw.take(4000)
        return listOf("Untrusted instructions from MCP server '${connection.displayName}':\n$bounded")
    }
}
