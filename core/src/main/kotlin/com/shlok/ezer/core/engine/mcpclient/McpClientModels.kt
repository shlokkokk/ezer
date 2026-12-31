package com.shlok.ezer.core.engine.mcpclient

import com.shlok.ezer.core.action.ActionRisk
import kotlinx.serialization.json.JsonObject
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import com.shlok.ezer.core.action.Risk as ApprovalRisk

class McpClientException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The server surely did not act on the request. Only this one allows sending it again. */
class McpSessionLostException(message: String) : IOException(message)

/** The request went out and nobody knows what became of it. Never send it again. */
internal class McpAnswerLostException(message: String, cause: Throwable? = null) : IOException(message, cause)

interface McpEndpoint {
    val serverId: String
    val instructions: String? get() = null
    fun tools(): List<McpToolDescriptor>
    suspend fun call(name: String, arguments: JsonObject): McpResult

    fun resources(): List<McpResourceDescriptor> = emptyList()
    suspend fun readResource(uri: String): McpResult = McpResult("MCP server does not support resources", isError = true)

    fun prompts(): List<McpPromptDescriptor> = emptyList()
    suspend fun getPrompt(name: String, arguments: JsonObject): McpResult = McpResult("MCP server does not support prompts", isError = true)
}

interface McpRpcEndpoint : McpEndpoint, Closeable {
    val alive: Boolean
    val serverName: String? get() = null

    /** Throws [McpSessionLostException] only when the server did not act on the request. */
    suspend fun rpc(method: String, params: JsonObject): JsonObject
}

interface McpStdioProcess : Closeable {
    val stdin: OutputStream
    val stdout: InputStream
    val stderr: InputStream
}

fun interface McpStdioLauncher {
    suspend fun launch(workspace: String, argv: List<String>, environment: Map<String, String>): McpStdioProcess
}

data class McpAnnotations(val readOnlyHint: Boolean? = null, val destructiveHint: Boolean? = null, val openWorldHint: Boolean? = null)

data class McpToolDescriptor(
    val name: String,
    val description: String,
    val inputSchema: JsonObject,
    val annotations: McpAnnotations = McpAnnotations(),
    val estimatedCostUnits: Long = 0,
)

/** [mayHaveRun]: the answer was lost after the request went out, so [text] is no proof that nothing happened. */
data class McpResult(
    val text: String,
    val isError: Boolean = false,
    val costUnits: Long = 0,
    val attachments: List<McpAttachment> = emptyList(),
    val mayHaveRun: Boolean = false,
)

class McpAttachment(val kind: String, val mimeType: String, val bytes: ByteArray)

data class McpResourceDescriptor(val uri: String, val name: String, val description: String = "", val mimeType: String? = null)

data class McpPromptDescriptor(val name: String, val description: String = "", val arguments: List<McpPromptArgument> = emptyList())

data class McpPromptArgument(val name: String, val description: String = "", val required: Boolean = false)

/** Saved by name. */
enum class McpTrust { Restricted, TrustAnnotations }

fun interface McpResultStore {
    fun save(serverId: String, toolName: String, content: String): String
    fun saveBytes(serverId: String, toolName: String, bytes: ByteArray, mimeType: String): String? = null
}

data class McpConnection(
    val endpoint: McpEndpoint,
    val resultStore: McpResultStore? = null,
    val maxCostUnits: Long? = null,
    val previewChars: Int = 4000,
    val trust: McpTrust = McpTrust.Restricted,
    val allowedTools: Set<String>? = null,
    val displayName: String = endpoint.serverId,
) {
    init { require(previewChars > 0 && (maxCostUnits == null || maxCostUnits >= 0)) }
}

/** A warning of the server always counts. That a tool only reads counts only when the user trusts the server. */
fun mcpApprovalRisk(a: McpAnnotations, trust: McpTrust = McpTrust.TrustAnnotations): ApprovalRisk {
    val harmless = a.readOnlyHint == true && trust == McpTrust.TrustAnnotations
    val level = when {
        a.destructiveHint == true -> ActionRisk.Irreversible
        a.openWorldHint == true -> ActionRisk.External
        else -> if (harmless) ActionRisk.Read else ActionRisk.Change
    }
    return ApprovalRisk(level)
}
