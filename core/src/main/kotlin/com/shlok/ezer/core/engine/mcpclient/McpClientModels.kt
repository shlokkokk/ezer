package com.shlok.ezer.core.engine.mcpclient

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.action.Risk as ApprovalRisk
import kotlinx.serialization.json.JsonObject
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

class McpClientException(message: String, cause: Throwable? = null) : Exception(message, cause)

class McpSessionLostException(message: String) : IOException(message)

interface McpEndpoint {
    val serverId: String
    val instructions: String? get() = null
    fun tools(): List<McpToolDescriptor>
    suspend fun call(name: String, arguments: JsonObject): McpResult
    fun resources(): List<McpResourceDescriptor> = emptyList()
    suspend fun readResource(uri: String): McpResult =
        McpResult("MCP server does not support resources", isError = true)
    fun prompts(): List<McpPromptDescriptor> = emptyList()
    suspend fun getPrompt(name: String, arguments: JsonObject): McpResult =
        McpResult("MCP server does not support prompts", isError = true)
}

interface McpRpcEndpoint : McpEndpoint, Closeable {
    val alive: Boolean
    val serverName: String? get() = null
    suspend fun rpc(method: String, params: JsonObject): JsonObject
}

interface McpStdioProcess : Closeable {
    val stdin: OutputStream
    val stdout: InputStream
    val stderr: InputStream
}

fun interface McpStdioLauncher {
    suspend fun launch(
        workspace: String,
        argv: List<String>,
        environment: Map<String, String>,
    ): McpStdioProcess
}

data class McpAnnotations(
    val readOnlyHint: Boolean? = null,
    val destructiveHint: Boolean? = null,
    val openWorldHint: Boolean? = null,
)

data class McpToolDescriptor(
    val name: String,
    val description: String,
    val inputSchema: JsonObject,
    val annotations: McpAnnotations = McpAnnotations(),
    val estimatedCostUnits: Long = 0,
)

data class McpResult(
    val text: String,
    val isError: Boolean = false,
    val costUnits: Long = 0,
    val attachments: List<McpAttachment> = emptyList(),
)

class McpAttachment(
    val kind: String,
    val mimeType: String,
    val bytes: ByteArray,
)

data class McpResourceDescriptor(
    val uri: String,
    val name: String,
    val description: String = "",
    val mimeType: String? = null,
)

data class McpPromptDescriptor(
    val name: String,
    val description: String = "",
    val arguments: List<McpPromptArgument> = emptyList(),
)

data class McpPromptArgument(
    val name: String,
    val description: String = "",
    val required: Boolean = false,
)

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
)

fun mcpApprovalRisk(a: McpAnnotations, trust: McpTrust = McpTrust.TrustAnnotations): ApprovalRisk = ApprovalRisk(
    when {
        a.destructiveHint == true -> ActionRisk.Irreversible
        a.openWorldHint == true -> ActionRisk.External
        a.readOnlyHint == true && trust == McpTrust.TrustAnnotations -> ActionRisk.Read
        else -> ActionRisk.Change
    },
)

/**
 * Shell-style command splitter without executing any shell.
 * Supports spaces, single/double quotes, backslash escapes outside single quotes, and empty `""` arguments.
 */
fun parseStdioCommand(line: String): List<String> {
    val args = mutableListOf<String>()
    val cur = StringBuilder()
    var inToken = false
    var inSingle = false
    var inDouble = false
    var i = 0
    while (i < line.length) {
        val c = line[i]
        when {
            inSingle -> {
                if (c == '\'') inSingle = false
                else { cur.append(c); inToken = true }
            }
            inDouble -> {
                when (c) {
                    '"' -> inDouble = false
                    '\\' -> {
                        if (i + 1 < line.length) {
                            cur.append(line[i + 1])
                            i++
                        } else {
                            cur.append('\\')
                        }
                        inToken = true
                    }
                    else -> { cur.append(c); inToken = true }
                }
            }
            c.isWhitespace() -> {
                if (inToken) {
                    args += cur.toString()
                    cur.setLength(0)
                    inToken = false
                }
            }
            c == '\'' -> { inSingle = true; inToken = true }
            c == '"' -> { inDouble = true; inToken = true }
            c == '\\' -> {
                if (i + 1 < line.length) {
                    cur.append(line[i + 1])
                    i++
                } else {
                    cur.append('\\')
                }
                inToken = true
            }
            else -> { cur.append(c); inToken = true }
        }
        i++
    }
    if (inSingle || inDouble) {
        throw IllegalArgumentException("Unclosed quote in stdio command")
    }
    if (inToken) args += cur.toString()
    return args
}
