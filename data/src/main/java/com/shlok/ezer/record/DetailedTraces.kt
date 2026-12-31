package com.shlok.ezer.record

import android.content.Context
import com.shlok.ezer.core.engine.run.trace.RunTrace
import com.shlok.ezer.core.engine.run.trace.TraceStore
import com.shlok.ezer.platform.AppInfo
import java.io.File

/** One switch for all runs; a ticket taken before setup cannot be reused after stop/re-enable. */
class DetailedTraces(context: Context, private val build: AppInfo) {
    interface Owner {
        val detailedTraces: DetailedTraces
    }

    companion object {
        fun of(context: Context): DetailedTraces = (context.applicationContext as? Owner)?.detailedTraces
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement DetailedTraces.Owner")
    }

    private val prefs = context.getSharedPreferences("trace_settings", Context.MODE_PRIVATE)
    val limitMiB: Int get() = prefs.getInt("limit_mib", TraceStore.DEFAULT_LIMIT_MIB)
    val store = TraceStore(File(context.noBackupFilesDir, "harness-traces"), storageLimitBytes = limitMiB * TraceStore.MIB)

    @Synchronized fun setLimitMiB(limit: Int) {
        require(limit > 0)
        store.setStorageLimit(limit * TraceStore.MIB)
        prefs.edit().putInt("limit_mib", limit).apply()
    }

    private var generation = 0L
    val enabled: Boolean get() = build.detailedTraces && prefs.getBoolean("enabled", build.adbLogs || build.debug)

    @Synchronized fun setEnabled(on: Boolean) {
        if (!build.detailedTraces || on == enabled) return
        generation++
        prefs.edit().putBoolean("enabled", on).apply()
        if (!on) store.stopAll()
    }

    @Synchronized fun ticket(): Long? = generation.takeIf { enabled }

    @Synchronized fun start(ticket: Long?, runId: String): RunTrace? =
        if (ticket == generation && enabled) store.start(runId) else null
}
