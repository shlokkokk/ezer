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
import java.io.InputStream
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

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
    private val stopping = AtomicBoolean(false)
    private var runner: Job? = null
    private var server: MiniHttpServer? = null
    private var process: Process? = null
    private var stdin: BufferedWriter? = null
    private var pendingNet: String? = null

    @Synchronized
    fun start(network: String) {
        if (runner?.isActive == true) {
            networkChanged(network)
            return
        }
        stopping.set(false)
        pendingNet = network
        stateDir.mkdirs()
        val srv = MiniHttpServer(
            bind = InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0),
            handler = ::ingress,
            accept = { _, remote -> remote.isLoopbackAddress },
            onError = onError,
        )
        srv.start()
        server = srv
        mutable.value = State.Starting
        runner = scope.launch {
            var backoffMs = 2_000L
            while (!stopping.get()) {
                val started = monotonicMs()
                val exit = runOnce(srv.port)
                if (stopping.get() || exit == null) break
                val lasted = monotonicMs() - started
                backoffMs = if (lasted > 60_000L) 2_000L else minOf(60_000L, backoffMs * 2L)
                delay(backoffMs)
            }
            mutable.value = State.Off
        }
    }

    @Synchronized
    fun networkChanged(network: String) {
        pendingNet = network
        sendNetwork(network)
    }

    fun stop() {
        stopping.set(true)
        val p: Process?
        val w: BufferedWriter?
        val srv: MiniHttpServer?
        synchronized(this) {
            p = process
            w = stdin
            stdin = null
            process = null
            srv = server
            server = null
            runner?.cancel()
            runner = null
        }
        try {
            w?.close()
        } catch (_: Exception) {
        }
        if (p != null) {
            if (!p.waitFor(STOP_WAIT_S, TimeUnit.SECONDS)) {
                p.destroyForcibly()
            }
        }
        srv?.stop()
        mutable.value = State.Off
    }

    fun logout() {
        sendRaw("""{"logout":true}""")
        val p = synchronized(this) { process }
        if (p != null) {
            p.waitFor(LOGOUT_WAIT_S, TimeUnit.SECONDS)
        }
        stop()
        stateDir.deleteRecursively()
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
        )
        return handler(forwarded)
    }

    internal fun secretForTest(): String = secret

    private fun runOnce(upstreamPort: Int): Int? {
        val pb = ProcessBuilder(binary.absolutePath)
        val env = pb.environment()
        env["EZER_TS_DIR"] = stateDir.absolutePath
        env["EZER_TS_UPSTREAM"] = "127.0.0.1:$upstreamPort"
        env["EZER_TS_SECRET"] = secret
        env["EZER_TS_HOSTNAME"] = hostname
        env["HOME"] = stateDir.absolutePath
        val proc = try {
            pb.start()
        } catch (e: Exception) {
            onError(e)
            mutable.value = State.Failed(e.message ?: "failed to start")
            return 1
        }
        val writer = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8))
        synchronized(this) {
            process = proc
            stdin = writer
        }
        val stderrThread = Thread({ drainStderr(proc.errorStream) }, "tailscale-stderr").apply {
            isDaemon = true
            start()
        }
        pendingNet?.let { sendNetwork(it) }
        var loggedOut = false
        try {
            proc.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    val ev = try {
                        json.decodeFromString<Event>(line)
                    } catch (_: Exception) {
                        continue
                    }
                    when (ev.state) {
                        "login" -> mutable.value = State.Login(ev.url)
                        "funnel" -> mutable.value = State.Funnel(ev.url, ev.user)
                        "ready" -> mutable.value = State.Ready(ev.url, ev.user)
                        "loggedOut" -> {
                            loggedOut = true
                            mutable.value = State.Off
                            break
                        }
                        else -> mutable.value = State.Failed(ev.message.ifBlank { ev.state })
                    }
                }
            }
        } catch (e: Exception) {
            if (!stopping.get()) onError(e)
        } finally {
            try {
                writer.close()
            } catch (_: Exception) {
            }
            stderrThread.join(1_000L)
            synchronized(this) {
                if (process === proc) {
                    process = null
                    stdin = null
                }
            }
        }
        return if (loggedOut) null else proc.waitFor()
    }

    private fun drainStderr(stream: InputStream) {
        val logFile = File(stateDir, "tailscale.log")
        val backupFile = File(stateDir, "tailscale.log.1")
        try {
            var written = if (logFile.isFile) logFile.length() else 0L
            var fos = FileOutputStream(logFile, true)
            val buf = ByteArray(4096)
            try {
                while (true) {
                    val r = stream.read(buf)
                    if (r == -1) break
                    if (written + r > MAX_LOG_BYTES) {
                        fos.close()
                        if (backupFile.exists()) backupFile.delete()
                        logFile.renameTo(backupFile)
                        fos = FileOutputStream(logFile, false)
                        written = 0L
                    }
                    fos.write(buf, 0, r)
                    written += r
                }
            } finally {
                fos.close()
            }
        } catch (_: Exception) {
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
