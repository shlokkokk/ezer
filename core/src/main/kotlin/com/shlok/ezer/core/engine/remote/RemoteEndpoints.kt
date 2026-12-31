package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.calls.PhoneCallPort
import com.shlok.ezer.core.engine.device.PhoneAccessEngine
import com.shlok.ezer.core.miniapp.InstallResult
import com.shlok.ezer.core.miniapp.MiniAppPort
import com.shlok.ezer.core.miniapp.PackageContent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

interface ProtocolEndpoint {
    val path: String
    fun rejected(status: Int, message: String, headers: Map<String, String> = emptyMap()): HttpResponse
    fun handle(
        req: HttpRequest,
        service: RemoteTaskService,
        phone: PhoneTools,
        desk: ExternalDesk?,
        serverVersion: String,
        onClient: (String?) -> Unit,
    ): HttpResponse
}

class RemoteEndpoints(
    private val tasks: RemoteTasks,
    private val serverVersion: String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val device: PhoneAccessEngine? = null,
    private val history: RemoteHistory? = null,
    private val records: RunExportSource? = null,
    private val calls: PhoneCallPort? = null,
    private val companion: RemoteCompanion? = null,
    private val log: RemoteTaskLog? = null,
    private val miniapps: (() -> MiniAppPort?)? = null,
    private val miniappInstall: (suspend (PackageContent) -> InstallResult)? = null,
    private val protocol: ProtocolEndpoint? = null,
    private val desk: ExternalDesk? = null,
    private val tokenClients: TokenClients? = null,
) {
    private val recent = LinkedHashMap<String, Long>()
    private val exportCache = RemoteTaskService.ExportCache()
    private val names = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > MAX_NAMES
    }
    private val activityFlow = MutableStateFlow(RemoteActivity())
    val activity: StateFlow<RemoteActivity> = activityFlow.asStateFlow()

    fun handle(req: HttpRequest, deviceAccess: Boolean = true): HttpResponse {
        val owner = req.accessOwner ?: "relay"
        val scopedBase = tasks.scope(owner)
        val (transport, src) = RemoteTaskLog.origin(req)
        val scopedTasks = if (log != null) LoggedRemoteTasks(scopedBase, log, transport, src) else scopedBase
        val scopedRecords = records?.scope(owner)
        val service = RemoteTaskService(scopedTasks, records = scopedRecords, sharedExportCache = exportCache).withExportOwner(owner)

        val effDevice = if (deviceAccess) device else null
        val effCalls = if (deviceAccess) calls else null
        val effMiniapps = if (deviceAccess) miniapps?.invoke() else null
        val effInstall = if (deviceAccess) miniappInstall else null
        val phone = PhoneTools(effDevice, effCalls, effMiniapps, effInstall)

        return when {
            protocol != null && req.path == protocol.path ->
                protocol.handle(req, service, phone, desk, serverVersion) { seen(req, transport, it) }
            req.path == RemoteTaskApi.ROOT || req.path.startsWith("${RemoteTaskApi.ROOT}/") -> {
                seen(req, transport, req.header("x-ezer-client"))
                if (companion != null && CompanionApi.owns(req.path)) CompanionApi(companion).handle(req)
                else RemoteTaskApi(service, serverVersion, effDevice, history, companion != null, phone).handle(req)
            }
            else -> RemoteTaskApi.error(404, "not_found", "No such endpoint")
        }
    }

    /** Noted when a request comes in, not when it is answered: a client that waits for a task is there all along. */
    private fun seen(req: HttpRequest, transport: RemoteTransport, reported: String?) {
        val now = clock()
        val name = TokenClients.normalize(reported)
        val known = synchronized(this) {
            if (name.isNotEmpty()) names[req.connection] = name
            val known = name.ifEmpty { names[req.connection].orEmpty() }
            recent["${req.connection}|$known"] = now
            recent.values.removeAll { now - it > RemoteHost.RECENT_MS }
            activityFlow.value = RemoteActivity(recent.size, now)
            known
        }
        if (req.accessClient != null || req.accessOwner == null) return
        // Several clients can share an address, and a key of its own already says which one it is.
        tokenClients?.seen(if (req.accessGrant == null) known else name, transport, req.accessGrant, usb = req.accessOwner == RemoteOwnership.USB)
    }

    companion object {
        private const val MAX_NAMES = 256
    }
}
