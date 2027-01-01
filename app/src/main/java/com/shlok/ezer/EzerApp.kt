package com.shlok.ezer

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.os.Process
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import com.shlok.ezer.calls.CallRuntime
import com.shlok.ezer.calls.CallTelecomAccess
import com.shlok.ezer.cap.phone.a11y.PhoneOcr
import com.shlok.ezer.cap.web.WebProxy
import com.shlok.ezer.capsule.CapsulePrefs
import com.shlok.ezer.capsule.CapsuleVoice
import com.shlok.ezer.capsule.handIn
import com.shlok.ezer.capsule.wordsGoTo
import com.shlok.ezer.contracts.CapsuleModeAccess
import com.shlok.ezer.contracts.WorkspaceKey
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.calls.PhoneCallPort
import com.shlok.ezer.core.engine.proactive.NoticeSource
import com.shlok.ezer.core.engine.remote.RemoteUploads
import com.shlok.ezer.core.engine.screen.user.CapturedScreen
import com.shlok.ezer.core.self.SelfPort
import com.shlok.ezer.diag.CrashGuard
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.diag.StartupReport
import com.shlok.ezer.frontdesk.ExternalDeskEntry
import com.shlok.ezer.frontdesk.textDeskBrain
import com.shlok.ezer.i18n.LanguagePacks
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.task.TaskService
import com.shlok.ezer.voice.ondevice.OnDeviceEngines
import dagger.hilt.EntryPoints
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The application: starts Ezer (`Startup.kt`) and answers what other modules ask for ([AppOwners]). Objects are made in
 * `Stores.kt` and `Services.kt`.
 */
@HiltAndroidApp
class EzerApp : Application(), AppOwners, com.shlok.ezer.home.HomeFaceOwner {
    override val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Both work before [onCreate] too: content providers start earlier. */
    override val stores: AppStores by lazy { EntryPoints.get(this, AppStores::class.java) }
    override val services: AppServices by lazy { EntryPoints.get(this, AppServices::class.java).also { it.self().app = this } }

    /** The widget and the shortcuts of the app icon. */
    internal val homeScreen by lazy { com.shlok.ezer.home.HomeScreen(this, taskState, conversations, recommendedTasks) }
    override val homeFace get() = homeScreen.face

    override fun ensureTaskChannels() = TaskService.ensureChannels(this)

    /** Read again each time: the mode can change in the settings. */
    override val capsuleModeAccess: CapsuleModeAccess get() = CapsulePrefs.get(this)

    override fun activeCallPortOrNull(): PhoneCallPort? =
        if (calls.settings.state.value.enabled) callPort else null

    override fun noticeSource(): NoticeSource? =
        proactive.noticeSource()

    override fun teachingBlocksTasks(): Boolean =
        teachOrNull?.blocksTasks() == true

    override fun workspaceEnv(wire: String): Map<String, String> =
        (WorkspaceKey.parse(wire) as? WorkspaceKey.Project)?.let { projectEnv.get(it.id) }.orEmpty()

    override fun activeNotifications(): Array<StatusBarNotification>? =
        proactive.activeNotifications()

    override val deskReportsEnding: (runKey: String, end: TaskState) -> Boolean =
        { runKey, end -> services.desks().orNull()?.reportsEnding(runKey, end) == true }

    override fun applyWebProxy() = WebProxy.apply(this)

    override fun selfPort(conversationId: String, runKey: String): SelfPort =
        AndroidSelfPort(this, conversationId, runKey)

    /** Android reports a new language here, also one chosen in its own settings. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (LanguagePacks.showQuick(this)) appScope.launch(Dispatchers.IO) { LanguagePacks.show(this@EzerApp) }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            OnDeviceEngines.shared.release()
            PhoneOcr.arabicScript?.release()
        }
    }

    override fun onCreate() {
        super.onCreate()
        StartupReport.last = runStartup(
            startupSteps(),
            inCrashLoop = { CrashGuard.crashLoop },
            onSkip = { skippedAutoStart = true },
            sinceProcessStart = { SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime() },
        ).also { EzerLog.i("EzerStartup", it.summary()) }
    }

    @Volatile private var skippedAutoStart = false

    override fun stopCapsuleNow() {
        capsule.stopNow()
    }

    override fun yieldCapsuleToTeaching() {
        capsule.yieldToTeaching()
    }

    override fun taskForWords(): String? = capsule.wordsGoTo()

    override fun handInToCapsule(shot: CapturedScreen?, words: String, task: String?, onSent: (line: (String) -> String) -> Unit): Boolean =
        capsule.handIn(shot, words, task) { kind -> onSent { CapsuleVoice.sent(kind, it) } }

    override fun externalDesk(uploads: RemoteUploads?): ExternalDeskEntry =
        ExternalDeskEntry(
            this, conversations, desks, deskTurns,
            buildTextDeskBrain = { id, choice, via -> textDeskBrain(this, { desks.background(it) }, id, choice, via) },
            uploads = uploads,
            handovers = handovers,
            work = ChatWorkNow(this),
        )

    override fun resumeSkippedAutoStart() {
        if (!skippedAutoStart) return
        skippedAutoStart = false
        val flags = FeatureFlags.get(this)
        if (flags.proactive()) proactive.start()
    }

    override fun ensureMcpRunning() {
        mcp.ensureRunning()
    }

    override fun ensureChannelsRunning() {
        channels.ensureRunning()
    }

    override fun ensureCallsIfReady() {
        val access = CallTelecomAccess(this)
        // Turned on is enough: a setup that failed once leaves no trace of itself, and has to be tried again.
        if (com.shlok.ezer.calls.CallSettings.turnedOn(this) || access.preparedOnEarlierBoot() || access.ready()) CallRuntime.of(this)
    }
}
