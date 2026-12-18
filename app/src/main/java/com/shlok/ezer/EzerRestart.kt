package com.shlok.ezer

import android.app.Activity
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Process
import com.shlok.ezer.calls.CallStandbyRecoveryJob
import com.shlok.ezer.cap.sandbox.RuntimePreparer
import com.shlok.ezer.mcp.McpService
import com.shlok.ezer.miniapp.NoticeFeedListener
import com.shlok.ezer.sandbox.SandboxService
import com.shlok.ezer.settings.ChatGptSignInService
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.task.TaskService

object EzerRestart {
    private val handler = Handler(Looper.getMainLooper())

    
    fun closeForRestore(context: Context) {
        val app = context.applicationContext as EzerApp
        stopAll(app)
        (context as? Activity)?.finishAndRemoveTask()
        runCatching { closeAllTasks(app.getSystemService(ActivityManager::class.java).appTasks) { it.finishAndRemoveTask() } }
        runCatching { app.getSystemService(NotificationManager::class.java)?.cancelAll() }
        handler.postDelayed({
            runCatching { app.getSystemService(NotificationManager::class.java)?.cancelAll() }
            Process.killProcess(Process.myPid())
        }, EXIT_DELAY_MS)
    }

    private fun stopAll(app: EzerApp) {
        runCatching { app.capsule.stopNow() }
        CallStandbyRecoveryJob.reconcile(app, authorized = false)
        runCatching { RuntimePreparer.stop(app) }
        runCatching { app.channels.stopAll { app.stopService(Intent(app, it)) } }
        runCatching { if (FeatureFlags.get(app).proactive()) app.proactive.pause() }
        runCatching { NoticeFeedListener.release(app) }
        runCatching { app.mcp.stopServer() }
        runCatching { app.chatGptSignIn.cancel() }
        runCatching { app.stopService(Intent(app, TaskService::class.java)) }
        runCatching { app.stopService(Intent(app, McpService::class.java)) }
        runCatching { app.stopService(Intent(app, SandboxService::class.java)) }
        runCatching { app.stopService(Intent(app, ChatGptSignInService::class.java)) }
    }

    
    private const val EXIT_DELAY_MS = 800L
}

internal fun <T> closeAllTasks(tasks: List<T>, close: (T) -> Unit) {
    tasks.forEach { runCatching { close(it) } }
}
