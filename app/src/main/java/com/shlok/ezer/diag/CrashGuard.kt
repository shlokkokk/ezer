package com.shlok.ezer.diag

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.os.Build
import java.io.File

object CrashGuard {
    private const val TAG = "EzerCrash"
    private const val TRACE_MAX = 64 * 1024
    private const val EXITS_MAX = 16

    @Volatile private var records: CrashRecords? = null

    
    @Volatile var crashLoop: Boolean = false
        private set

    fun dir(app: Application) = File(app.filesDir, "crash")

    fun records(app: Application): CrashRecords = records ?: CrashRecords(dir(app)).also { records = it }

    fun install(app: Application) {
        val store = records(app)
        val process = runCatching { Application.getProcessName() }.getOrNull() ?: app.packageName
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { store.recordUncaught(thread, error, process) }
            runCatching { EzerLog.e(TAG, "uncaught exception on ${thread.name}", error) }
            runCatching { EzerLog.flush() }
            if (previous != null) previous.uncaughtException(thread, error)
            else {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { store.importExits(exits(app)) }.onFailure { EzerLog.w(TAG, "could not read process exit reasons", it) }
        }
        crashLoop = store.inCrashLoop()
        if (crashLoop) EzerLog.w(TAG, "crash loop: skipping background auto start this launch")
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private fun exits(app: Application): List<CrashRecords.Exit> {
        val am = app.getSystemService(ActivityManager::class.java) ?: return emptyList()
        return am.getHistoricalProcessExitReasons(app.packageName, 0, EXITS_MAX).mapNotNull { info ->
            val kind = when (info.reason) {
                ApplicationExitInfo.REASON_ANR -> CrashRecords.Kind.Anr
                ApplicationExitInfo.REASON_CRASH_NATIVE -> CrashRecords.Kind.Native
                ApplicationExitInfo.REASON_LOW_MEMORY -> CrashRecords.Kind.LowMemory
                else -> return@mapNotNull null
            }
            CrashRecords.Exit(
                atMs = info.timestamp,
                kind = kind,
                process = info.processName ?: app.packageName,
                description = info.description.orEmpty(),
                details = "importance: ${info.importance}\npss: ${info.pss} KB\nrss: ${info.rss} KB\nstatus: ${info.status}",
                trace = { if (kind == CrashRecords.Kind.Anr) readTrace(info) else null },
            )
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private fun readTrace(info: ApplicationExitInfo): String? = info.traceInputStream?.use { input ->
        val buf = ByteArray(TRACE_MAX)
        var n = 0
        while (n < TRACE_MAX) {
            val r = input.read(buf, n, TRACE_MAX - n)
            if (r < 0) break
            n += r
        }
        String(buf, 0, n)
    }
}
