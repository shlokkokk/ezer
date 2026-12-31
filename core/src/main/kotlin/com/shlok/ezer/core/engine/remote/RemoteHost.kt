package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.engine.device.PhoneAccessEngine
import kotlinx.coroutines.flow.StateFlow
import java.net.InetAddress
import java.net.InetSocketAddress

data class RemoteActivity(
    val recentClients: Int = 0,
    val lastRequestAtMs: Long? = null,
)

class RemoteHost(
    tasks: RemoteTasks,
    token: () -> String?,
    port: Int,
    allowAllInterfaces: Boolean = false,
    serverVersion: String = "0",
    clock: () -> Long = System::currentTimeMillis,
    onError: (Throwable) -> Unit = {},
    loopbackToken: () -> String? = { null },
    device: PhoneAccessEngine? = null,
    history: RemoteHistory? = null,
    records: RunExportSource? = null,
    protocol: ProtocolEndpoint? = null,
    endpoints: RemoteEndpoints? = null,
    grants: ((String) -> String?)? = null,
) {
    private val router = endpoints ?: RemoteEndpoints(
        tasks = tasks,
        serverVersion = serverVersion,
        clock = clock,
        device = device,
        history = history,
        records = records,
        protocol = protocol,
    )
    private val access = RemoteAccess(
        token = token,
        clock = clock,
        loopbackToken = loopbackToken,
        protocol = protocol,
        grants = grants,
    )
    private val server = MiniHttpServer(
        bind = bindAddress(allowAllInterfaces, port),
        handler = ::handle,
        accept = { local, remote -> RemoteAccess.privateAddress(local) && RemoteAccess.privateAddress(remote) },
        onError = onError,
    )

    val activity: StateFlow<RemoteActivity> get() = router.activity
    val boundPort: Int get() = server.port

    fun handle(req: HttpRequest): HttpResponse = access.handle(req) { authed ->
        router.handle(authed, deviceAccess = true)
    }

    fun start() = server.start()
    fun stop() = server.stop()

    companion object {
        const val RECENT_MS = 10L * 60_000L

        fun bindAddress(allowAllInterfaces: Boolean, port: Int): InetSocketAddress {
            // The wildcard without an address listens on IPv6 as well.
            return if (allowAllInterfaces) InetSocketAddress(port) else InetSocketAddress(InetAddress.getByName("127.0.0.1"), port)
        }
    }
}
