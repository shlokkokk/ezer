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

    /** [afterCrash] runs when the crash is written down and the app is about to end. */
    fun install(app: Application, afterCrash: () -> Unit = {}) {
        val store = records(app)
        val process = runCatching { Application.getProcessName() }.getOrNull() ?: app.packageName
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { store.recordUncaught(thread, error, process) }
            runCatching { EzerLog.e(TAG, "uncaught exception on ${thread.name}", error) }
            runCatching { EzerLog.flush() }
            runCatching(afterCrash)
            if (previous != null) previous.uncaughtException(thread, error)
            else {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val last = history(app)
                last.firstOrNull()?.let { EzerLog.i(TAG, "the app ended before this start: ${ending(it)}") }
                store.importExits(exits(app, last))
            }.onFailure { EzerLog.w(TAG, "could not read process exit reasons", it) }
        }
        crashLoop = store.inCrashLoop()
        if (crashLoop) EzerLog.w(TAG, "crash loop: skipping background auto start this launch")
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private fun history(app: Application): List<ApplicationExitInfo> =
        app.getSystemService(ActivityManager::class.java)?.getHistoricalProcessExitReasons(app.packageName, 0, EXITS_MAX).orEmpty()

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private fun ending(info: ApplicationExitInfo): String =
        "${reason(info.reason)} at ${java.time.Instant.ofEpochMilli(info.timestamp)}, status ${info.status}, importance ${info.importance}, " +
            "${info.pss / 1024} MB${info.description?.let { ", $it" }.orEmpty()}"

    /** Numbers of `ApplicationExitInfo`. Some are newer than the oldest Android that Ezer runs on. */
    internal fun reason(code: Int): String = when (code) {
        1 -> "closed itself"
        2 -> "killed by a signal"
        3 -> "phone was low on memory"
        4 -> "crash"
        5 -> "native crash"
        6 -> "not responding"
        7 -> "failed to start"
        8 -> "a permission changed"
        9 -> "used too much of the phone"
        10 -> "stopped by the user"
        11 -> "the phone user was stopped"
        12 -> "something it needs ended"
        14 -> "frozen by the system"
        15 -> "the app was turned off or on"
        16 -> "updated"
        else -> "other ($code)"
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private fun exits(app: Application, history: List<ApplicationExitInfo>): List<CrashRecords.Exit> {
        return history.mapNotNull { info ->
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
