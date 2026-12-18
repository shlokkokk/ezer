package com.shlok.ezer.cap.sandbox

import com.shlok.ezer.diag.EzerLog
import android.content.Context
import android.content.Intent
import android.util.Log
import com.shlok.ezer.core.cap.sandbox.SandboxStatus
import com.shlok.ezer.sandbox.SandboxService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object RuntimePreparer {
    private const val TAG = "RuntimePreparer"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var job: Job? = null
    
    @Volatile private var failed = false

    
    val current: Job? get() = job?.takeIf { it.isActive }

    
    @Synchronized
    fun ensure(context: Context, retryFailed: Boolean = false): Job? {
        current?.let { return it }
        val app = context.applicationContext
        val state = SandboxState.get(app)
        if (!needsWork(
                state.status.value, state.installedVersion, BundledRuntime.VERSION,
                skipBroken = failed && !retryFailed, pendingPackages = state.pendingPackageRestore.isFile,
            )
        ) return null
        val j = scope.launch {
            try {
                RootfsInstaller.create(app).install { _, _ -> }
                failed = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = true
                EzerLog.w(TAG, "runtime preparation failed", e)
            }
        }
        job = j
        try {
            SandboxForeground.start(app)
        } catch (e: Exception) {
            Log.i(TAG, "preparing without the foreground notification: $e")
        }
        return j
    }

    
    @Synchronized
    fun stop(context: Context) {
        job?.cancel()
        job = null
        context.applicationContext.stopService(Intent(context.applicationContext, SandboxService::class.java))
    }

    
    internal fun needsWork(
        status: SandboxStatus, installed: String?, bundled: String, skipBroken: Boolean, pendingPackages: Boolean = false,
    ): Boolean = when (status) {
        is SandboxStatus.Unsupported, is SandboxStatus.Installing -> false
        is SandboxStatus.Ready -> installed != bundled || (status.network && pendingPackages)
        SandboxStatus.NotInstalled -> true
        is SandboxStatus.Broken -> !skipBroken
    }
}
