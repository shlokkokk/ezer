package com.shlok.ezer.cap.sandbox

import com.shlok.ezer.diag.EzerLog
import android.content.Context
import android.os.Build
import com.shlok.ezer.core.cap.sandbox.RootfsExtractor
import com.shlok.ezer.core.sandbox.SandboxStatus
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.DigestInputStream
import java.security.MessageDigest
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.platform
import com.shlok.ezer.strings.device

class RuntimeBundle(
    val version: String,
    val sha256: String,
    
    val maxBytes: Long,
    val maxEntries: Int,
    val open: () -> InputStream,
) {
    companion object {
        fun bundled(context: Context): RuntimeBundle = RuntimeBundle(
            BundledRuntime.VERSION, BundledRuntime.SHA256,
            BundledRuntime.FILE_BYTES + BundledRuntime.FILE_BYTES / 4 + (64L shl 20), BundledRuntime.ENTRIES + 1000,
        ) { context.assets.open(BundledRuntime.ASSET) }
    }
}

internal val InstallStep.label: String get() = when (this) {
    InstallStep.Check -> S.device.installCheck
    InstallStep.Extract -> S.device.installExtract
    InstallStep.Configure -> S.device.installConfigure
    InstallStep.Skills -> S.device.installSkills
    InstallStep.Done -> S.platform.resultCompleted
}

private val TRANSIENT_APK_ERRORS = listOf(
    "network connection aborted",
    "could not connect to server",
    "network error",
    "DNS lookup error",
    "remote server returned error",
    "operation timed out",
    "temporary error",
    "package mentioned in index not found",
    "Connection reset by peer",
    "Host is unreachable",
    "Network unreachable",
    "Network is down",
)

internal fun isTransientApkFailure(output: String): Boolean =
    TRANSIENT_APK_ERRORS.any { output.contains(it, ignoreCase = true) }

class RootfsInstaller(
    private val dirs: SandboxDirs,
    private val state: SandboxState,
    private val bundle: RuntimeBundle,
    private val abis: () -> List<String> = { Build.SUPPORTED_ABIS.toList() },
    private val freeBytes: () -> Long = { dirs.root.parentFile?.usableSpace ?: 0L },
    
    private val selfTest: suspend () -> Pair<Int, String> = { runSelfTest(dirs) },
    
    private val procReadable: (String) -> Boolean = ::hostCanRead,
    private val prepareDev: (File) -> Unit = { ProotDevices.prepareRootfsDev(it, dirs.gate) },
    
    private val clientScript: () -> ByteArray? = { null },
    private val dnsServers: () -> List<String> = { emptyList() },
    private val syncSkills: suspend () -> Unit = {},
    
    private val runApk: (suspend (List<String>) -> Pair<Int, String>)? = null,
) {
    private val fresh get() = File(dirs.root, "rootfs.new")
    private val old get() = File(dirs.root, "rootfs.old")
    private val pendingPackages get() = state.pendingPackageRestore
    
    private val restoreDue get() = runApk != null && pendingPackages.isFile && state.networkAllowed

    
    suspend fun install(onProgress: (InstallStep, Int) -> Unit) = dirs.tree.exclusive {
        withContext(Dispatchers.IO) {
            val upToDate = state.installedVersion == bundle.version
            if (state.completedStep() == InstallStep.Done && state.status.value is SandboxStatus.Ready && upToDate) {
                if (restoreDue) {
                    state.installing(InstallStep.Configure.label, PERCENT.getValue(InstallStep.Configure))
                    try {
                        reinstallUserPackages()
                    } finally {
                        state.cleared()
                    }
                }
                onProgress(InstallStep.Done, 100)
                return@withContext
            }
            var step = state.completedStep()?.let { done -> STEPS.getOrNull(STEPS.indexOf(done) + 1) } ?: InstallStep.Check
            if (state.completedStep() == InstallStep.Done && !upToDate) step = InstallStep.Check
            try {
                for (s in STEPS.drop(STEPS.indexOf(step))) {
                    onProgress(s, PERCENT.getValue(s))
                    state.installing(s.label, PERCENT.getValue(s))
                    run(s)
                    state.markStep(s, bundle.version)
                }
            } catch (e: CancellationException) {
                state.markBroken(S.device.installInterrupted)
                throw e
            } catch (e: Exception) {
                state.markBroken(e.message ?: e.javaClass.simpleName)
                throw e
            } finally {
                state.cleared()
            }
        }
    }

    
    suspend fun reset() = dirs.exclusiveWrite {
        state.resetting()
        try {
            deleteReachable(dirs.root)
            deleteReachable(dirs.tmp)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            state.markBroken(S.device.sandboxResetFailed(reason = e.message ?: e.javaClass.simpleName))
        } finally {
            state.cleared()
        }
    }

    private suspend fun run(s: InstallStep) {
        when (s) {
            InstallStep.Check -> check()
            InstallStep.Extract -> extractAndSwap()
            InstallStep.Configure -> configure()
            InstallStep.Skills -> syncSkills()
            InstallStep.Done -> deleteReachable(old)
        }
    }

    
    private fun extractAndSwap() {
        RootfsExtractor.deleteTree(fresh)
        deleteReachable(old)
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            DigestInputStream(BufferedInputStream(bundle.open(), 1 shl 16), digest).use { raw ->
                val keepOpen = object : FilterInputStream(raw) { override fun close() = Unit }
                RootfsExtractor.extractTar(XZInputStream(keepOpen), fresh, maxBytes = bundle.maxBytes, maxEntries = bundle.maxEntries)
                val buf = ByteArray(1 shl 16)
                while (raw.read(buf) >= 0) Unit
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (actual != bundle.sha256) throw IOException(S.device.installChecksum)
        } catch (e: Exception) {
            RootfsExtractor.deleteTree(fresh)
            throw IOException(S.device.installUnpackFailed(message = e.message ?: e.javaClass.simpleName), e)
        }
        if (Files.exists(dirs.rootfs.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            dirs.ensureHome()
            val extra = userPackages(readWorld(dirs.rootfs), readWorld(fresh))
            val pending = (readPending() + extra).distinct()
            if (pending.isNotEmpty()) writePending(pending)
            Files.move(dirs.rootfs.toPath(), old.toPath(), StandardCopyOption.ATOMIC_MOVE)
        }
        Files.move(fresh.toPath(), dirs.rootfs.toPath(), StandardCopyOption.ATOMIC_MOVE)
        deleteReachable(old)
    }

    private suspend fun check() {
        if ("arm64-v8a" !in abis()) throw IOException(S.device.installUnsupported)
        val free = freeBytes()
        val need = 2 * bundle.maxBytes
        if (free < need) throw IOException(S.device.installNoSpace(needed = need shr 20, free = free / (1 shl 20)))
        val (code, out) = selfTest()
        val lines = out.lines().map { it.trim() }
        if (code != 0 || lines.firstOrNull() != "ezerrun ok") {
            throw IOException(S.device.installCannotStart(reason = lines.lastOrNull { it.isNotEmpty() } ?: S.device.installExitCode(code = code.toString())))
        }
        state.recordIsolation(lines.firstOrNull { it.startsWith("seccomp unavailable") }?.removePrefix("seccomp unavailable:")?.trim())
    }

    private suspend fun configure() {
        writeInRootfs("etc/hosts", "127.0.0.1 localhost\n::1 localhost\n")
        writeInRootfs("etc/resolv.conf", dnsServers().ifEmpty { FALLBACK_DNS }.joinToString("") { "nameserver $it\n" })
        val client = clientScript() ?: throw IOException(S.device.installNoClient)
        writeInRootfs("usr/local/bin/ezer", client, executable = true)
        prepareDev(dirs.rootfs)
        writeProcStandIns()
        reinstallUserPackages()
    }

    
    private suspend fun reinstallUserPackages() {
        val apk = runApk?.takeIf { restoreDue } ?: return
        try {
            val packages = readPending()
            val remaining = if (packages.isEmpty()) packages else restore(apk, packages)
            if (remaining.isEmpty()) Files.deleteIfExists(pendingPackages.toPath())
            else if (remaining != packages) writePending(remaining)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EzerLog.w(TAG, "reinstalling user packages failed", e)
        }
    }

    
    private suspend fun restore(apk: suspend (List<String>) -> Pair<Int, String>, packages: List<String>): List<String> {
        val (updated, updateOut) = apk(listOf("update", "-q"))
        if (updated != 0) {
            EzerLog.w(TAG, "package index unreachable ($updated), keeping $packages for later: ${updateOut.takeLast(2000)}")
            return packages
        }
        val (code, out) = apk(listOf("add", "-q") + packages)
        if (code == 0) return emptyList()
        if (isTransientApkFailure(out)) {
            EzerLog.w(TAG, "package download failed ($code), keeping $packages for later: ${out.takeLast(2000)}")
            return packages
        }
        if (packages.size == 1) {
            EzerLog.w(TAG, "dropping user package $packages ($code): ${out.takeLast(2000)}")
            return emptyList()
        }
        return packages.filter { name ->
            val (c, o) = apk(listOf("add", "-q", name))
            if (c == 0) return@filter false
            val keep = isTransientApkFailure(o)
            EzerLog.w(TAG, if (keep) "keeping $name for later ($c): ${o.takeLast(2000)}" else "dropping user package $name ($c): ${o.takeLast(2000)}")
            keep
        }
    }

    private fun writePending(packages: List<String>) {
        AtomicFiles.write(pendingPackages, packages.joinToString("\n", postfix = "\n"), durable = true)
    }

    private fun readPending(): List<String> = if (pendingPackages.isFile) worldEntries(pendingPackages.readText()) else emptyList()

    
    private fun readWorld(rootfs: File): List<String> =
        runCatching { dirs.gate.openRead(rootfs, "etc/apk/world").use { String(it.input().readBytes(), Charsets.UTF_8) } }
            .map(::worldEntries).getOrDefault(emptyList())

    
    private fun writeInRootfs(rel: String, text: String) = writeInRootfs(rel, text.toByteArray(), executable = false)

    private fun writeInRootfs(rel: String, bytes: ByteArray, executable: Boolean) {
        try {
            dirs.gate.replace(dirs.rootfs, rel, bytes, mode = if (executable) 493 /* 0755 */ else 420 /* 0644 */)
        } catch (e: com.shlok.ezer.core.workspace.SandboxError) {
            throw IOException("$rel cannot be written in the rootfs (${e.code})")
        }
    }

    
    private fun deleteReachable(dir: File) {
        val parent = dir.parentFile ?: return
        dirs.gate.deleteTree(parent, dir.name)
    }

    
    private fun writeProcStandIns() {
        RootfsExtractor.deleteTree(dirs.procStandIns)
        dirs.procStandIns.mkdirs()
        for ((name, content) in procStandInContents()) {
            if (!procReadable("/proc/$name")) File(dirs.procStandIns, name).writeText(content)
        }
    }

    companion object {
        private const val TAG = "RootfsInstaller"
        
        private const val RESTORE_TIMEOUT_SEC = 600

        
        internal fun worldEntries(text: String): List<String> = text.split(Regex("\\s+")).filter { it.isNotEmpty() }

        
        internal fun userPackages(oldWorld: List<String>, newWorld: List<String>): List<String> {
            val bundled = newWorld.toSet()
            return oldWorld.filter { it !in bundled }.distinct()
        }

        private val STEPS = InstallStep.entries.toList()
        private val PERCENT = mapOf(
            InstallStep.Check to 0, InstallStep.Extract to 5, InstallStep.Configure to 90, InstallStep.Skills to 95, InstallStep.Done to 100,
        )

        
        fun create(context: Context): RootfsInstaller {
            val app = context.applicationContext
            val dirs = SandboxDirs(app)
            return RootfsInstaller(
                dirs, SandboxState.get(app), RuntimeBundle.bundled(app),
                clientScript = { runCatching { app.assets.open("sandbox/ezer").use { it.readBytes() } }.getOrNull() },
                dnsServers = { AndroidSandbox.dns(app) },
                syncSkills = { SkillsSync.sync(dirs) },
                runApk = { args ->
                    val network = SandboxState.get(app).networkAllowed
                    launchApk(dirs, network, if (network) sandboxProxyProvider(app) else "", args)
                },
            )
        }

        
        private suspend fun launchApk(dirs: SandboxDirs, network: Boolean, proxy: String, args: List<String>): Pair<Int, String> {
            val ws = File(dirs.tmp, "apk-restore")
            dirs.ensureBindSources(ws)
            val cmd = ProcRunner.argv(
                dirs, ws, "", RESTORE_TIMEOUT_SEC, network, dirs.procStandIns.list()?.sorted().orEmpty(),
                listOf("/bin/sh", "-c", "exec apk \"\$@\"", "sh") + args,
            )
            val o = AndroidSandbox.launch(cmd, ProcRunner.env(dirs, null, null, "", proxy), RESTORE_TIMEOUT_SEC * 1000L + 10_000)
            return o.exitCode to String(o.output, Charsets.UTF_8)
        }

        private fun hostCanRead(path: String): Boolean = runCatching { File(path).inputStream().use { it.read() }; true }.getOrDefault(false)

        private suspend fun runSelfTest(dirs: SandboxDirs): Pair<Int, String> {
            val o = AndroidSandbox.launch(listOf(dirs.lib("libezerrun.so").path, "--self-test"), emptyMap(), 15_000)
            return o.exitCode to String(o.output, Charsets.UTF_8)
        }

        private fun procStandInContents(): Map<String, String> {
            val cpus = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            val bootSec = System.currentTimeMillis() / 1000
            return linkedMapOf(
                "stat" to buildString {
                    append("cpu  0 0 0 0 0 0 0 0 0 0\n")
                    for (i in 0 until cpus) append("cpu$i 0 0 0 0 0 0 0 0 0 0\n")
                    append("intr 0\nctxt 0\nbtime $bootSec\nprocesses 1\nprocs_running 1\nprocs_blocked 0\nsoftirq 0 0 0 0 0 0 0 0 0 0 0\n")
                },
                "loadavg" to "0.00 0.00 0.00 1/1 1\n",
                "uptime" to "1.00 1.00\n",
                "version" to "Linux version ${System.getProperty("os.version") ?: "0"} (ezer@sandbox) #1 SMP PREEMPT\n",
                "vmstat" to "nr_free_pages 0\nnr_inactive_anon 0\nnr_active_anon 0\nnr_inactive_file 0\nnr_active_file 0\npgpgin 0\npgpgout 0\npswpin 0\npswpout 0\n",
            )
        }
    }
}
