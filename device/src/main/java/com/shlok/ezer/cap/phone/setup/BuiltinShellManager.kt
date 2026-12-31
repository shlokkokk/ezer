package com.shlok.ezer.cap.phone.setup

import com.shlok.ezer.diag.EzerLog
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.Settings
import android.util.Log
import com.shlok.ezer.core.engine.device.AdbPortFinder
import com.shlok.ezer.core.engine.device.AdbClientConnection
import com.shlok.ezer.core.device.adb.ConnectCandidates
import com.shlok.ezer.core.engine.device.AdbPairingClient
import com.shlok.ezer.core.device.adb.AdbServiceTypes
import com.shlok.ezer.core.engine.device.AdbTlsSocket
import com.shlok.ezer.core.engine.device.AdbPortScanner
import com.shlok.ezer.core.engine.device.NioAdbPortScanner
import com.shlok.ezer.core.device.adb.PortCache
import com.shlok.ezer.core.engine.device.ShellEngine
import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.BuiltinShellPlatform
import com.shlok.ezer.core.engine.device.HandoffProtocol
import com.shlok.ezer.core.engine.device.CommandQuoting
import com.shlok.ezer.core.device.shell.RecoveryCapability
import com.shlok.ezer.core.device.shell.RecoveryConsent
import com.shlok.ezer.core.engine.device.WirelessAutoOn
import com.shlok.ezer.core.device.shell.ShellCommandRunner
import com.shlok.ezer.core.device.shell.ShizukuPlatformState
import com.shlok.ezer.core.device.shell.SuAnswer
import com.shlok.ezer.core.engine.device.SuProbeHelper
import com.shlok.ezer.cap.phone.shell.HelperHub
import com.shlok.ezer.cap.phone.shell.adb.AndroidAdb
import com.shlok.ezer.cap.phone.shell.adb.NsdAdbServiceFinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.Inet4Address
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference

class BuiltinShellManager(context: Context, private val hub: HelperHub, private val consent: () -> RecoveryConsent) {
    private val app = context.applicationContext
    private var started = false

    private val _scanningPorts = MutableStateFlow(false)
    
    val scanningPorts: StateFlow<Boolean> = _scanningPorts.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    
    val root = RootControl(app, scope) { engine.rootChanged() }

    
    val shizuku = ShizukuController(app, hub) { engine.shizukuChanged() }

    private val platform: AndroidPlatform by lazy {
        AndroidPlatform(
            app, hub, root, shizuku, scope,
            { lastConnectCandidates = it },
            { _scanningPorts.value = it },
            { lastHelperLaunchStage = it },
        )
    }

    
    @Volatile var lastConnectCandidates: ConnectCandidates? = null
        private set

    
    @Volatile var lastHelperLaunchStage: String? = null
        private set

    
    val wirelessAutoOn: WirelessAutoOn by lazy {
        WirelessAutoOn(
            wants = { consent().wants(RecoveryCapability.AutoWirelessDebugging) },
            canWrite = { app.checkSelfPermission(CommandQuoting.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED },
            usable = { !DeveloperSettings.wirelessDebuggingMissing(app.contentResolver) },
            read = platform::wirelessDebugging,
            write = { DeveloperSettings.writeWirelessDebuggingOn(app.contentResolver) },
        )
    }

    
    val engine: ShellEngine by lazy {
        ShellEngine(
            platform, hub.shell, scope, Dispatchers.IO, autoOn = wirelessAutoOn,
        )
    }

    
    val commandRunner = ShellCommandRunner { command ->
        withContext(Dispatchers.IO) {
            if (hub.shell.value == null && engine.shizukuStart) {
                engine.need()
                withTimeoutOrNull(SHIZUKU_COMMAND_WAIT_MS) { hub.shell.first { it != null } }
            }
            val running = hub.shell.value
            if (running != null) {
                running.runCommand(command)?.getString("output").orEmpty()
            } else {
                platform.connect().use { it.exec(command).readText() }
            }
        }
    }

    
    val usbScript = UsbStartScript(app, hub)

    val shizukuStarter: ShizukuStarter by lazy {
        ShizukuStarter(
            installed = shizuku::files,
            running = { refreshShizuku().running },
            connected = { hub.shell.value != null },
            run = { command -> withTimeoutOrNull(SHIZUKU_START_MS) { commandRunner.exec(command) } },
            onStarted = shizuku::askPermission,
        ).also { starter -> scope.launch { hub.shell.filterNotNull().collect { starter.onConnected() } } }
    }

    fun startShizuku() { scope.launch { shizukuStarter.start() } }

    
    fun need() {
        engine.need()
        usbScript.refresh()
    }

    
    fun refreshShizuku(): ShizukuPlatformState {
        val before = shizuku.state.value
        val after = shizuku.refresh()
        if (after != before) engine.shizukuChanged()
        return after
    }

    
    fun refreshShizukuAsync() {
        scope.launch(Dispatchers.IO) { refreshShizuku() }
    }

    
    suspend fun connectWithPort(port: Int) {
        platform.manualPort.set(port)
        engine.retry()
    }

    @Synchronized
    fun start() {
        if (started || Build.VERSION.SDK_INT < MIN_SDK) return
        started = true
        usbScript.start()
        root.refresh()
        refreshShizukuAsync()
        val e = engine
        app.contentResolver.registerContentObserver(
            DeveloperSettings.wirelessDebuggingUri, false,
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = e.wirelessDebuggingChanged()
            },
        )
        runCatching {
            app.getSystemService(ConnectivityManager::class.java).registerNetworkCallback(
                NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) = e.wifiAvailable()
                },
            )
        }
        e.start()
        shizuku.start(refreshNow = false)
    }

    private class AndroidPlatform(
        private val app: Context,
        private val hub: HelperHub,
        private val root: RootControl,
        private val shizuku: ShizukuController,
        private val scope: CoroutineScope,
        private val candidates: (ConnectCandidates) -> Unit,
        private val scanning: (Boolean) -> Unit,
        private val launchStage: (String) -> Unit,
    ) : BuiltinShellPlatform {
        
        val manualPort = AtomicReference<Int?>(null)
        private val scan = AdbPortScanner(NioAdbPortScanner(), ::localHosts, { AdbPortScanner.parseRange(portRangeText()) })
        private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        private val finder = NsdAdbServiceFinder(app)
        private val portCache = object : PortCache {
            override fun load() = prefs.getInt("port", 0).takeIf { it > 0 }
            override fun save(port: Int) { prefs.edit().putInt("port", port).apply() }
        }

        override fun paired() = Build.VERSION.SDK_INT >= MIN_SDK && prefs.getBoolean("paired", false)

        override fun setPaired(paired: Boolean) {
            prefs.edit().putBoolean("paired", paired).apply()
        }

        override fun rootStart() = root.rootStart()

        override fun setRootAnswer(answer: SuAnswer?) = root.setStartAnswer(answer)

        override fun requestRootStart(): Boolean {
            root.requestStart()
            return true
        }

        override fun shizukuState(): ShizukuPlatformState = shizuku.state.value

        override suspend fun launchHelperViaShizuku(): BuiltinShellFailure? {
            shizuku.launchHelper()?.let { return it }
            dropRootShizukuHelper()
            return null
        }

        
        private suspend fun dropRootShizukuHelper() {
            val bound = withTimeoutOrNull(HANDOFF_WAIT_MS) { hub.shell.first { it != null } } ?: return
            val uid = runCatching { bound.identity()[0] }.getOrNull() ?: return
            if (!HandoffProtocol.mustDropRoot(uid)) return
            repeat(HANDOFF_ATTEMPTS) { attempt ->
                val started = runCatching {
                    bound.startShellHelper(app.applicationInfo.sourceDir, app.packageName, Process.myUid(), ownCertPin(app), hub.issueLaunchNonce())
                }.getOrDefault(false)
                if (!started) {
                    EzerLog.w(TAG, "shizuku runs as root and could not start a shell helper; keeping the root one")
                    launchStage("shizuku_root_shell_start_failed")
                    return
                }
                if (withTimeoutOrNull(HANDOFF_WAIT_MS) { hub.shell.first { it != null && it !== bound } } != null) {
                    Log.i(TAG, "shizuku runs as root: switched to a shell helper")
                    launchStage("shizuku_root_shell_switched")
                    shizuku.stopHelper()
                    return
                }
                EzerLog.w(TAG, "shell helper from shizuku root did not hand off (attempt ${attempt + 1})")
            }
            launchStage("shizuku_root_shell_handoff_timeout")
            EzerLog.w(TAG, "shell helper from shizuku root did not hand off; keeping the root one")
        }

        
        override suspend fun launchHelperAsRoot(): SuAnswer? {
            val su = RootShell.su() ?: return null.also { root.suGone() }
            val command = HandoffProtocol.rootCommand(app.applicationInfo.sourceDir, app.packageName, Process.myUid(), ownCertPin(app))
            val p = RootShell.start(SuProbeHelper.shellArgs(su, command))
            val before = hub.shell.value
            try {
                val uid = try {
                    runInterruptible { RootShell.readUid(p, ROOT_ASK_MS) }
                } catch (e: TimeoutException) {
                    return SuAnswer.NoAnswer
                } catch (e: ExecutionException) {
                    return SuAnswer.Denied
                }
                when (uid) {
                    null -> return SuAnswer.Denied
                    HandoffProtocol.SHELL_UID -> Unit
                    else -> return SuAnswer.WrongUid
                }
                p.outputStream.apply {
                    write(HandoffProtocol.stdinLine(hub.issueLaunchNonce()))
                    flush()
                }
                withTimeoutOrNull(HANDOFF_WAIT_MS) { hub.shell.first { s -> s != null && s !== before } }
                return SuAnswer.Granted
            } finally {
                runCatching { p.outputStream.close() }
                if (!p.waitFor(2, TimeUnit.SECONDS)) p.destroy()
            }
        }

        override fun localPortAuthorized() = prefs.getBoolean(KEY_LOCAL_PORT, false)

        override fun setLocalPortAuthorized(on: Boolean) {
            prefs.edit().putBoolean(KEY_LOCAL_PORT, on).apply()
        }

        override suspend fun launchHelperViaLocalPort() {
            val tls = AndroidAdb.tls(AndroidAdb.identity(app))
            launchOver { AdbClientConnection.open(LOCALHOST, AdbPortFinder.TCPIP_PORT, tls, timeoutMs = LOCAL_PORT_TIMEOUT_MS) }
        }

        override suspend fun authorizeLocalPort(): Boolean = runCatching {
            val tls = AndroidAdb.tls(AndroidAdb.pairingIdentity(app))
            AdbClientConnection.open(LOCALHOST, AdbPortFinder.TCPIP_PORT, tls, timeoutMs = LOCAL_PORT_TIMEOUT_MS, offerKey = true).close()
            Log.i(PAIRING_TAG, "local adb port accepted our key")
            true
        }.getOrElse {
            Log.i(PAIRING_TAG, "local adb port not authorized: ${it.message}")
            false
        }

        override fun usbStarted() = prefs.getBoolean("usbStarted", false)

        override fun setUsbStarted(on: Boolean) {
            prefs.edit().putBoolean("usbStarted", on).apply()
        }

        override fun wirelessDebugging(): Boolean? =
            Settings.Global.getString(app.contentResolver, DeveloperSettings.ADB_WIFI_ENABLED)?.let { it == "1" }

        override fun wifiConnected(): Boolean = runCatching {
            val cm = app.getSystemService(ConnectivityManager::class.java)
            @Suppress("DEPRECATION")
            cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
        }.getOrDefault(true)

        override suspend fun findPairingPorts(timeoutMs: Long): List<Int> =
            finder.findPorts(AdbServiceTypes.PAIRING, timeoutMs)
                .also { Log.i(PAIRING_TAG, if (it.isNotEmpty()) "found pairing ports $it" else "no pairing window within $timeoutMs ms") }

        override fun pair(port: Int, code: String) {
            AdbPairingClient(AndroidAdb.tls(AndroidAdb.pairingIdentity(app))).pair(LOCALHOST, port, code)
        }

        override suspend fun launchHelper() {
            launchStage("preparing")
            val tls = AndroidAdb.tls(AndroidAdb.identity(app))
            launchOver { connect(tls) }
        }

        
        private suspend fun launchOver(open: suspend () -> AdbClientConnection) {
            val command = HandoffProtocol.command(app.applicationInfo.sourceDir, app.packageName, Process.myUid(), ownCertPin(app))
            launchStage("adb_connecting")
            val connection = open()
            launchStage("adb_connected")
            val before = hub.shell.value
            connection.use {
                val stream = it.exec(command)
                launchStage("exec_opened")
                stream.write(HandoffProtocol.stdinLine(hub.issueLaunchNonce()))
                launchStage("launch_nonce_written")
                val handedOff = withTimeoutOrNull(HANDOFF_WAIT_MS) { hub.shell.first { s -> s != null && s !== before } }
                launchStage(if (handedOff != null) "handoff_received" else "handoff_timeout")
            }
        }

        suspend fun connect(tls: AdbTlsSocket = AndroidAdb.tls(AndroidAdb.identity(app))): AdbClientConnection =
            AdbPortFinder(
                ::tlsPort, finder, portCache, report = candidates, scan = scan, manual = { manualPort.getAndSet(null) }, scanning = scanning,
            ).connect { host, port -> AdbClientConnection.open(host, port, tls) }

        
        private fun localHosts(): List<String> = listOf(LOCALHOST) + runCatching {
            val cm = app.getSystemService(ConnectivityManager::class.java)
            @Suppress("DEPRECATION")
            cm.allNetworks.filter { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
                .flatMap { cm.getLinkProperties(it)?.linkAddresses.orEmpty() }
                .mapNotNull { (it.address as? Inet4Address)?.hostAddress }
        }.getOrDefault(emptyList())

        
        private fun portRangeText(): String? = runCatching { File(PORT_RANGE_FILE).readText() }.getOrNull()

        override fun stopHelper() {
            val remaining = hub.shell.value
            hub.detachShizuku(remaining)
            val unbind = shizuku.prepareStop()
            if (unbind || remaining != null) {
                scope.launch(Dispatchers.IO) {
                    if (unbind) shizuku.unbindService()
                    if (remaining != null) runCatching { remaining.destroy() }
                }
            }
        }

        override fun forget() {
            root.turnOffStart()
            hub.forget()
            AndroidAdb.forget(app)
            prefs.edit().remove("port").remove(KEY_LOCAL_PORT).apply()
        }

        @SuppressLint("PrivateApi")
        private fun tlsPort(): Int? = runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                .invoke(null, TLS_PORT_PROPERTY) as String?
        }.getOrNull()?.trim()?.toIntOrNull()
    }

    companion object {
        
        const val MIN_SDK = Build.VERSION_CODES.S
        private const val PREFS = "builtin_shell"
        private const val SHIZUKU_COMMAND_WAIT_MS = 5_000L
        private const val SHIZUKU_START_MS = 10_000L
        
        private const val PAIRING_TAG = "EzerPairing"
        private const val TAG = "EzerBuiltinShell"
        
        private const val TLS_PORT_PROPERTY = "service.adb.tls.port"
        private const val LOCALHOST = AdbPortFinder.LOCALHOST
        private const val KEY_LOCAL_PORT = "localPortAuthorized"
        private const val LOCAL_PORT_TIMEOUT_MS = 3_000
        private const val PORT_RANGE_FILE = "/proc/sys/net/ipv4/ip_local_port_range"
        private const val HANDOFF_WAIT_MS = 15_000L
        
        private const val HANDOFF_ATTEMPTS = 2
        
        private const val ROOT_ASK_MS = 45_000L
    }
}
