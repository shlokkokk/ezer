package com.shlok.ezer.core.engine.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

class TailscaleNode(
    private val binary: File,
    private val stateDir: File,
    private val scope: CoroutineScope,
    private val handler: (HttpRequest) -> HttpResponse,
    private val onError: (Throwable) -> Unit = {},
    private val hostname: String = "ezer",
    private val random: SecureRandom = SecureRandom(),
    private val monotonicMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    sealed interface State {
        data object Off : State
        data object Starting : State
        data class Login(val url: String) : State
        data class Funnel(val url: String, val user: String) : State
        data class Ready(val url: String, val user: String) : State
        data class Failed(val message: String) : State
    }

    @Serializable
    internal data class Event(
        val state: String = "",
        val url: String = "",
        val user: String = "",
        val message: String = "",
    )

    private val mutable = MutableStateFlow<State>(State.Off)
    val state: StateFlow<State> = mutable.asStateFlow()

    private val json = Json { ignoreUnknownKeys = true }
    private val secret = generateSecret()
    private var runner: Job? = null
    private var server: MiniHttpServer? = null
    private var process: Process? = null
    private var stdin: BufferedWriter? = null
    private var pendingNet: String? = null

    @Synchronized
    fun start(network: String) {
        pendingNet = network
        if (runner?.isActive == true) {
            sendNetwork(network)
            return
        }
        val srv = server ?: MiniHttpServer(
            bind = InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0),
            handler = ::ingress,
            accept = { _, remote -> remote.isLoopbackAddress },
            onError = onError,
        ).also {
            it.start()
            server = it
        }
        mutable.value = State.Starting
        runner = scope.launch {
            var backoffMs = FIRST_BACKOFF_MS
            while (true) {
                val started = monotonicMs()
                val exit = runOnce(srv.port) ?: return@launch
                if (mutable.value !is State.Failed) mutable.value = State.Failed("exit $exit")
                if (monotonicMs() - started > LAST_BACKOFF_MS) backoffMs = FIRST_BACKOFF_MS
                delay(backoffMs)
                backoffMs = minOf(LAST_BACKOFF_MS, backoffMs * 2L)
            }
        }
    }

    @Synchronized
    fun networkChanged(network: String) {
        pendingNet = network
        sendNetwork(network)
    }

    fun stop() {
        val p = synchronized(this) {
            runner?.cancel()
            runner = null
            server?.stop()
            server = null
            process.also {
                process = null
                stdin = null
            }
        }
        if (p != null) end(p)
        mutable.value = State.Off
    }

    fun logout() {
        val p = synchronized(this) {
            // Without this it would be started again as soon as it has logged out.
            runner?.cancel()
            runner = null
            sendRaw("""{"logout":true}""")
            process
        }
        p?.waitFor(LOGOUT_WAIT_S, TimeUnit.SECONDS)
        stop()
        stateDir.deleteRecursively()
    }

    private fun end(p: Process) {
        runCatching { p.outputStream.close() }
        if (!p.waitFor(STOP_WAIT_S, TimeUnit.SECONDS)) p.destroyForcibly()
    }

    internal fun ingress(req: HttpRequest): HttpResponse {
        val provided = req.header("x-ezer-tailscale") ?: return HttpResponse.empty(403)
        if (!RemoteAccess.same(provided, secret)) return HttpResponse.empty(403)
        val rawCaller = req.header("x-ezer-caller") ?: ""
        val caller = if (CALLER_RE.matches(rawCaller)) rawCaller else "?"
        val stripped = req.headers.filterKeys { k ->
            !k.equals("x-ezer-tailscale", ignoreCase = true) &&
                !k.equals("x-ezer-caller", ignoreCase = true)
        }
        val forwarded = HttpRequest(
            method = req.method,
            path = req.path,
            headers = stripped,
            body = req.body,
            remote = ANY_LOCAL,
            query = req.query,
            source = "relay|$caller",
            watch = req.watch,
        )
        return handler(forwarded)
    }

    internal fun secretForTest(): String = secret

    /** How it ended, or null when it was ended on purpose. */
    private fun runOnce(upstreamPort: Int): Int? {
        val proc = try {
            launchProcess(upstreamPort) ?: return null
        } catch (e: Exception) {
            onError(e)
            mutable.value = State.Failed(e.message ?: "failed to start")
            return -1
        }
        val log = Thread({ drainStderr(proc.errorStream) }, "tailscale-stderr").apply {
            isDaemon = true
            start()
        }
        var loggedOut = false
        try {
            proc.inputStream.bufferedReader(Charsets.UTF_8).forEachLine { line ->
                val ev = runCatching { json.decodeFromString<Event>(line) }.getOrNull() ?: return@forEachLine
                if (ev.state == "loggedOut") loggedOut = true
                val now = stateOf(ev)
                synchronized(this) { if (process === proc) mutable.value = now }
            }
        } catch (e: Exception) {
            if (synchronized(this) { process === proc }) onError(e)
        }
        val code = runCatching { proc.waitFor() }.getOrDefault(-1)
        runCatching { log.join(1_000L) }
        return synchronized(this) {
            val onPurpose = process !== proc || loggedOut
            if (process === proc) {
                process = null
                stdin = null
            }
            if (onPurpose) null else code
        }
    }

    /** Null when it was stopped just before: a process started then would never be ended. */
    @Synchronized
    private fun launchProcess(upstreamPort: Int): Process? {
        if (runner == null) return null
        stateDir.mkdirs()
        val pb = ProcessBuilder(binary.absolutePath)
        pb.environment() += mapOf(
            "EZER_TS_DIR" to stateDir.absolutePath,
            "EZER_TS_UPSTREAM" to "127.0.0.1:$upstreamPort",
            "EZER_TS_SECRET" to secret,
            "EZER_TS_HOSTNAME" to hostname,
            "HOME" to stateDir.absolutePath,
        )
        val proc = pb.start()
        process = proc
        stdin = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8))
        pendingNet?.let(::sendNetwork)
        return proc
    }

    private fun stateOf(ev: Event): State = when (ev.state) {
        "login" -> State.Login(ev.url)
        "funnel" -> State.Funnel(ev.url, ev.user)
        "ready" -> State.Ready(ev.url.removeSuffix("/"), ev.user)
        "loggedOut" -> State.Off
        else -> State.Failed(ev.message)
    }

    /** Has to read to the end even when nothing can be kept: a full pipe stops the process. */
    private fun drainStderr(stream: InputStream) {
        val logFile = File(stateDir.parentFile, "tailscale.log")
        val earlier = File(stateDir.parentFile, "tailscale.log.1")
        val buf = ByteArray(4096)
        try {
            while (true) {
                val r = stream.read(buf)
                if (r == -1) return
                try {
                    if (logFile.length() + r > MAX_LOG_BYTES) {
                        earlier.delete()
                        logFile.renameTo(earlier)
                    }
                    FileOutputStream(logFile, true).use { it.write(buf, 0, r) }
                } catch (_: IOException) {
                    // The log is only for looking up problems.
                }
            }
        } catch (_: IOException) {
            // Ended.
        }
    }

    private fun sendNetwork(network: String) {
        val line = formatNetworkLine(network) ?: return
        sendRaw(line)
    }

    private fun sendRaw(line: String) {
        synchronized(this) {
            val w = stdin ?: return
            try {
                w.write(line)
                w.write("\n")
                w.flush()
            } catch (_: Exception) {
            }
        }
    }

    private fun generateSecret(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    companion object {
        const val BINARY = "libezerts.so"
        private const val FIRST_BACKOFF_MS = 2_000L
        private const val LAST_BACKOFF_MS = 60_000L
        private const val STOP_WAIT_S = 3L
        private const val LOGOUT_WAIT_S = 20L
        private const val MAX_LOG_BYTES = 256L * 1024L
        private val CALLER_RE = Regex("^[0-9A-Fa-f.:]{2,45}$")
        private val ANY_LOCAL = InetAddress.getByName("0.0.0.0")

        internal fun formatNetworkLine(network: String): String? {
            val trimmed = network.trim()
            if (trimmed.isEmpty()) return null
            val obj = try {
                Json.parseToJsonElement(trimmed).jsonObject
            } catch (_: Exception) {
                return null
            }
            return buildJsonObject { put("net", obj) }.toString()
        }
    }
}
