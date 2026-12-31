package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.calls.PhoneCallPort
import com.shlok.ezer.core.engine.device.PhoneAccessEngine
import com.shlok.ezer.core.miniapp.InstallResult
import com.shlok.ezer.core.miniapp.MiniAppPort
import com.shlok.ezer.core.miniapp.PackageContent
import kotlinx.serialization.json.JsonObject

data class RemoteTool(
    val name: String,
    val description: String,
    val schema: JsonObject,
    val readOnly: Boolean = false,
)

class RemoteToolError(message: String) : Exception(message)

class PhoneTools(
    device: PhoneAccessEngine? = null,
    calls: PhoneCallPort? = null,
    miniapps: MiniAppPort? = null,
    miniappInstall: (suspend (PackageContent) -> InstallResult)? = null,
) {
    private val deviceTools = device?.let { DeviceTools(it) }
    private val callTools = calls?.let { CallTools(it) }
    private val miniAppTools = miniapps?.let { MiniAppTools(it, miniappInstall) }

    val tools: List<RemoteTool> = buildList {
        deviceTools?.let { addAll(it.tools) }
        callTools?.let { addAll(it.tools) }
        miniAppTools?.let { addAll(it.tools) }
    }

    private val names = tools.map { it.name }.toSet()

    fun has(name: String): Boolean = name in names

    suspend fun call(name: String, args: JsonObject): JsonObject = when {
        deviceTools != null && deviceTools.tools.any { it.name == name } -> deviceTools.call(name, args)
        callTools != null && callTools.tools.any { it.name == name } -> callTools.call(name, args)
        miniAppTools != null && miniAppTools.tools.any { it.name == name } -> miniAppTools.call(name, args)
        else -> throw RemoteToolError("Unknown tool: $name")
    }

    companion object {
        val HTTP_ROUTES: Map<String, Pair<String, String>> = mapOf(
            "/device/wake" to ("POST" to DeviceTools.WAKE),
            "/device/unlock" to ("POST" to DeviceTools.UNLOCK),
            "/calls" to ("GET" to CallTools.STATE),
            "/calls/dial" to ("POST" to CallTools.DIAL),
            "/calls/answer" to ("POST" to CallTools.ANSWER),
            "/calls/hangup" to ("POST" to CallTools.HANGUP),
            "/calls/takeover" to ("POST" to CallTools.TAKEOVER),
            "/miniapps" to ("GET" to MiniAppTools.LIST),
            "/miniapps/authoring" to ("GET" to MiniAppTools.AUTHORING),
            "/miniapps/open" to ("POST" to MiniAppTools.OPEN),
            "/miniapps/query" to ("POST" to MiniAppTools.QUERY),
            "/miniapps/run" to ("POST" to MiniAppTools.RUN),
            "/miniapps/save" to ("POST" to MiniAppTools.SAVE),
            "/miniapps/import" to ("POST" to MiniAppTools.IMPORT),
        )
    }
}
