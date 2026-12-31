package com.shlok.ezer.mcp

import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.core.engine.mcp.McpServer
import android.content.Context
import android.content.Intent
import android.util.Log
import com.shlok.ezer.contracts.ExternalDeskOwner
import com.shlok.ezer.contracts.MiniAppsAccess
import com.shlok.ezer.core.engine.remote.RemoteAccess
import com.shlok.ezer.core.engine.remote.RemoteActivity
import com.shlok.ezer.core.engine.remote.RemoteHost
import com.shlok.ezer.core.engine.remote.RemoteEndpoints
import com.shlok.ezer.core.engine.remote.RemoteTaskLog
import com.shlok.ezer.core.engine.remote.RelayClient
import com.shlok.ezer.core.engine.remote.RelayGateway
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import com.shlok.ezer.settings.RelaySettings
import com.shlok.ezer.settings.TailscaleSettings
import com.shlok.ezer.core.engine.remote.TailscaleNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import com.shlok.ezer.core.engine.mcp.UsbConnection
import com.shlok.ezer.core.engine.device.HandoffProtocol
import com.shlok.ezer.device.AndroidDeviceAccess
import com.shlok.ezer.core.engine.remote.RemoteTasks
import com.shlok.ezer.core.engine.remote.RunExportSource
import com.shlok.ezer.task.RemoteRunExport
import com.shlok.ezer.task.RemoteTaskHub
import com.shlok.ezer.settings.McpSettings
import com.shlok.ezer.settings.McpUsbSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface

sealed interface McpServerState {
    data object Off : McpServerState
    data class Listening(val port: Int) : McpServerState
    data class Failed(val message: String) : McpServerState
}

class McpRuntime(
    private val context: Context, val settings: McpSettings, val usb: McpUsbSettings, private val tasks: RemoteTasks,
    val device: AndroidDeviceAccess,
    val relaySettings: RelaySettings,
    private val history: com.shlok.ezer.core.engine.remote.RemoteHistory? = null,
    calls: com.shlok.ezer.core.calls.PhoneCallPort? = null,
    companion: com.shlok.ezer.core.engine.remote.RemoteCompanion? = null,
    oauthStore: com.shlok.ezer.settings.RelayOAuthStore? = null,
    val tailscaleSettings: TailscaleSettings = TailscaleSettings(File(context.filesDir, "settings")),
) {
    private val _state = MutableStateFlow<McpServerState>(McpServerState.Off)
    val state: StateFlow<McpServerState> = _state.asStateFlow()
    @Volatile private var host: RemoteHost? = null
    private var hostListen = McpModes.Listen.Off
    private val records: RunExportSource? = (tasks as? RemoteTaskHub)?.let { hub -> RemoteRunExport(hub) { com.shlok.ezer.record.RunRecordStore.of(context).let { it } } }
    
    val taskLog = RemoteTaskLog(File(context.filesDir, RemoteTaskLog.FILE))
    
    val tokenClients = com.shlok.ezer.core.engine.remote.TokenClients(
        load = { File(context.filesDir, TOKEN_CLIENTS_FILE).takeIf { it.isFile }?.readText() },
        save = { text -> com.shlok.ezer.core.engine.workspace.FileSaver.write(File(context.filesDir, TOKEN_CLIENTS_FILE), text.toByteArray(), durable = false) })
    private val mcpServer = McpServer(onProblem = { EzerLog.w(TAG, "MCP error", it) })
    private val endpoints = RemoteEndpoints(tasks, com.shlok.ezer.platform.AppInfo.of(context).versionName, device = device.access, history = history, records = records, calls = calls, companion = companion,
        log = taskLog, tokenClients = tokenClients,
        miniapps = {
            runCatching { MiniAppsAccess.of(context).port }
                .onFailure { EzerLog.w("McpRuntime", "mini apps unavailable over MCP", it) }.getOrNull()
        },
        miniappInstall = { content ->
            MiniAppsAccess.of(context).install(content, com.shlok.ezer.core.miniapp.AppOrigin.Imported)
        },
        protocol = mcpServer,
        desk = ExternalDeskOwner.of(context, tasks.fileAccess?.uploads))
    
    val oauth = com.shlok.ezer.core.engine.remote.RemoteOAuth(
        issuer = { publicBase() },
        resourcePath = mcpServer.path,
        load = { runCatching { oauthStore?.load() }.onFailure { EzerLog.w("McpRuntime", "oauth store unreadable", it) }.getOrNull() },
        save = { text -> oauthStore?.save(text) })
    private val relayAccess = RemoteAccess(token = { if (relaySettings.config.value.enabled) settings.token() else null }, oauth = oauth, protocol = mcpServer,
        grants = { t -> if (relaySettings.config.value.enabled) tokenClients.grantFor(t) else null })
    private val relay = RelayClient(CoroutineScope(SupervisorJob() + Dispatchers.IO), { req ->
        oauth.handle(req) ?: relayAccess.handle(req) { endpoints.handle(it) }
    })
    private val relayNetwork = RelayNetwork(context, relay::networkChanged)
    val relayState get() = relay.state

    private val tailscaleAccess = RemoteAccess(token = { if (tailscaleOn) settings.token() else null }, oauth = oauth, protocol = mcpServer,
        grants = { t -> if (tailscaleOn) tokenClients.grantFor(t) else null })
    
    val tailscale: TailscaleNode? = File(context.applicationInfo.nativeLibraryDir, TailscaleNode.BINARY).takeIf { it.isFile }?.let { bin ->
        TailscaleNode(bin, File(context.noBackupFilesDir, "tailscale"), CoroutineScope(SupervisorJob() + Dispatchers.IO), { req ->
            oauth.handle(req) ?: tailscaleAccess.handle(req) { endpoints.handle(it) }
        }, onError = { EzerLog.w(TAG, "tailscale link error", it) })
    }
    private val tailscaleNetwork = TailscaleNetwork(context) { tailscale?.networkChanged(it) }

    
    val remoteMode: String get() = when {
        tailscale == null -> TailscaleSettings.GATEWAY
        else -> tailscaleSettings.config.value.mode ?: if (relaySettings.config.value.paired) TailscaleSettings.GATEWAY else TailscaleSettings.TAILSCALE
    }
    private val relayOn get() = remoteMode == TailscaleSettings.GATEWAY && relaySettings.config.value.enabled
    private val tailscaleOn get() = remoteMode == TailscaleSettings.TAILSCALE && tailscale != null && tailscaleSettings.config.value.on
    private val active get() = listen() != McpModes.Listen.Off || relayOn || tailscaleOn
    
    val remoteOn get() = relayOn || tailscaleOn

    
    fun publicBase(): String? = if (remoteMode == TailscaleSettings.TAILSCALE)
        (tailscale?.state?.value as? TailscaleNode.State.Ready)?.url
    else relaySettings.config.value.gateway?.let { g -> runCatching { RelayGateway.parse(g).toString().removeSuffix("/") }.getOrNull() }

    fun setRemoteMode(mode: String) {
        tailscaleSettings.setMode(mode)
        apply()
    }

    fun setTailscaleEnabled(on: Boolean) {
        if (!on) { tailscaleNetwork.stop(); tailscale?.stop() }
        try { tailscaleSettings.setEnabled(on) } finally { if (!on) apply() }
        if (on) apply()
    }

    
    fun logoutTailscale() {
        tailscaleNetwork.stop()
        tailscale?.logout()
        tailscaleSettings.setEnabled(false)
        apply()
        oauth.revokeAll()
    }

    
    val activity: RemoteActivity get() = if (active) endpoints.activity.value else RemoteActivity()

    
    suspend fun pairRelay(gateway: String, code: String) {
        check(!relaySettings.config.value.paired) { "Unpair the previous gateway first" }
        val remote = RelayGateway(RelayGateway.parse(gateway), RelayGateway.http())
        val paired = remote.pair(code)
        try { relaySettings.save(paired) }
        catch (e: Exception) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { runCatching { remote.unpair(paired.deviceToken) } }
            throw e
        }
    }

    fun setRelayEnabled(on: Boolean) {
        if (!on) { relayNetwork.stop(); relay.stop() }
        try { relaySettings.setEnabled(on) } finally { if (!on) apply() }
        if (on) apply()
    }

    suspend fun unpairRelay() {
        setRelayEnabled(false)
        relaySettings.pairing()?.let { RelayGateway(RelayGateway.parse(it.gateway), RelayGateway.http()).unpair(it.deviceToken) }
        relaySettings.clear()
        oauth.revokeAll()
    }

    fun listen(): McpModes.Listen = McpModes.listen(settings.enabled.value, usb.enabled.value)

    
    fun setEnabled(on: Boolean) {
        settings.setEnabled(on)
        apply()
    }

    
    fun setUsbEnabled(on: Boolean) {
        if (on) usb.enable() else usb.disable()
        apply()
    }

    
    fun setPort(port: Int) {
        settings.setPort(port)
        writeUsbScript()
        apply()
    }

    
    private fun apply() {
        if (active) ensureRunning() else {
            context.stopService(Intent(context, McpService::class.java))
            _state.value = McpServerState.Off
        }
    }

    
    fun ensureRunning() {
        if (!active) return
        runCatching { context.startForegroundService(Intent(context, McpService::class.java)) }
            .onFailure { e ->
                EzerLog.w(TAG, "could not start computer access service", e)
                _state.value = McpServerState.Failed(e.message ?: e::class.simpleName.orEmpty())
            }
    }

    
    @Synchronized internal fun sync(): Boolean {
        val want = listen()
        if (host != null && (hostListen != want || host!!.boundPort != settings.port)) stopListener()
        if (want == McpModes.Listen.Off) _state.value = McpServerState.Off
        val ok = want != McpModes.Listen.Off && (host != null || startServer(want))
        if (ok && usb.enabled.value) runCatching { usb.publish(host!!.boundPort) }.onFailure { EzerLog.w(TAG, "cannot write USB connection info", it) }
        else usb.unpublish()
        val remoteOn = relayOn
        if (remoteOn) {
            val pairing = relaySettings.pairing()
            if (pairing != null) { relayNetwork.start(); relay.start(pairing) }
            else { relayNetwork.stop(); relay.stop(); relaySettings.setEnabled(false) }
        } else { relayNetwork.stop(); relay.stop() }
        val tailscaleUp = tailscaleOn
        if (tailscaleUp) { tailscaleNetwork.start(); tailscale!!.start(tailscaleNetwork.current()) }
        else { tailscaleNetwork.stop(); tailscale?.stop() }
        return ok || remoteOn && relaySettings.config.value.enabled || tailscaleUp
    }

    private fun startServer(want: McpModes.Listen): Boolean {
        val network = want == McpModes.Listen.PrivateNetworks
        val h = RemoteHost(tasks, { if (settings.enabled.value) settings.token() else null }, settings.port, allowAllInterfaces = network,
            serverVersion = com.shlok.ezer.platform.AppInfo.of(context).versionName, onError = { EzerLog.w(TAG, "computer access server error", it) },
            loopbackToken = usb::token, device = device.access, protocol = mcpServer, endpoints = endpoints, grants = tokenClients::grantFor)
        return try {
            h.start()
            host = h
            hostListen = want
            _state.value = McpServerState.Listening(h.boundPort)
            true
        } catch (e: Exception) {
            EzerLog.w(TAG, "could not listen on port ${settings.port}", e)
            _state.value = McpServerState.Failed(e.message ?: e::class.simpleName.orEmpty())
            false
        }
    }

    @Synchronized fun stopServer() {
        relayNetwork.stop()
        relay.stop()
        tailscaleNetwork.stop()
        tailscale?.stop()
        stopListener()
    }

    private fun stopListener() {
        host?.stop()
        host = null
        hostListen = McpModes.Listen.Off
        if (_state.value is McpServerState.Listening) _state.value = McpServerState.Off
    }

    
    fun writeUsbScript() {
        val dir = context.getExternalFilesDir(null) ?: return
        val f = File(dir, UsbConnection.SCRIPT)
        val text = UsbConnection.script(
            scriptPath = shortPath(f.absolutePath),
            helperScript = File(dir, HandoffProtocol.USB_SCRIPT).absolutePath,
            infoPath = File(dir, UsbConnection.INFO_FILE).absolutePath,
            component = "${context.packageName}/${McpService::class.java.name}",
            onAction = McpModes.ACTION_USB_ON, offAction = McpModes.ACTION_USB_OFF, port = settings.port,
        )
        if (runCatching { f.readText() }.getOrNull() == text) return
        check(AtomicFiles.write(f, text, durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.DeleteAndRetry)) { "rename failed" }
    }

    
    fun usbCommand(): String {
        val path = context.getExternalFilesDir(null)?.let { File(it, UsbConnection.SCRIPT).absolutePath }
            ?: "/storage/emulated/0/Android/data/${context.packageName}/files/${UsbConnection.SCRIPT}"
        return "adb shell sh " + shortPath(path)
    }

    
    fun issueToken(token: String, source: String) = tokenClients.issue(token, source)

    
    fun removeTokenClient(id: String) {
        val c = tokenClients.clients.value.firstOrNull { it.id == id } ?: return
        when (c.kind) {
            com.shlok.ezer.core.engine.remote.TokenKind.Shared -> { settings.regenerate(); tokenClients.clearShared(); mcpServer.forget(com.shlok.ezer.core.engine.remote.RemoteOwnership.NETWORK) }
            com.shlok.ezer.core.engine.remote.TokenKind.Own -> { tokenClients.remove(id); mcpServer.forget(id) }
            com.shlok.ezer.core.engine.remote.TokenKind.Usb -> Unit
        }
    }

    interface Owner {
        val mcp: McpRuntime
    }

    companion object {
        fun of(context: Context): McpRuntime = (context.applicationContext as? Owner)?.mcp
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement McpRuntime.Owner")

        private const val TAG = "EzerMcp"
        private const val TOKEN_CLIENTS_FILE = "token-clients.json"

        
        private fun shortPath(path: String) = HandoffProtocol.usbScriptCommand(path).removePrefix("adb shell sh ")

        
        fun addresses(): List<String> = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress && RemoteAccess.privateAddress(it) }
                .mapNotNull { it.hostAddress }
                .distinct()
        }.getOrDefault(emptyList())

        fun url(address: String, port: Int) = "http://$address:$port${McpServer.PATH}"

        
        fun clientConfig(url: String, token: String): String = """
            {
              "mcpServers": {
                "ezer": {
                  "type": "http",
                  "url": "$url",
                  "headers": { "Authorization": "Bearer $token" }
                }
              }
            }
        """.trimIndent()
    }
}
