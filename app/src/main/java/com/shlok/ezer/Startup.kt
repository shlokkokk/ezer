package com.shlok.ezer

import android.text.format.DateFormat
import com.shlok.ezer.cap.phone.a11y.ArabicScriptOcr
import com.shlok.ezer.cap.phone.a11y.PhoneOcr
import com.shlok.ezer.cap.phone.a11y.ScreenAccessibility
import com.shlok.ezer.cap.phone.a11y.overlayThemeWrapper
import com.shlok.ezer.cap.phone.setup.RestoreWishSync
import com.shlok.ezer.cap.phone.setup.recoveryAccessFactory
import com.shlok.ezer.cap.phone.shell.HelperDownloadPolicy
import com.shlok.ezer.cap.phone.shell.HelperDownloadPolicyAccess
import com.shlok.ezer.cap.phone.shell.helperDownloadPolicyFactory
import com.shlok.ezer.cap.phonedata.PhoneDataAutoGrant
import com.shlok.ezer.cap.sandbox.RuntimePreparer
import com.shlok.ezer.cap.sandbox.SandboxDirs
import com.shlok.ezer.cap.sandbox.SandboxState
import com.shlok.ezer.cap.sandbox.SkillsSync
import com.shlok.ezer.cap.sandbox.grantedFolderStoreFactory
import com.shlok.ezer.cap.sandbox.sandboxProxyProvider
import com.shlok.ezer.cap.web.WebProxy
import com.shlok.ezer.capsule.CapsuleMode
import com.shlok.ezer.capsule.CapsulePrefs
import com.shlok.ezer.core.agent.FailureTexts
import com.shlok.ezer.core.cap.sandbox.SandboxStatus
import com.shlok.ezer.core.net.NetProxy
import com.shlok.ezer.core.screen.vision.ModelImage
import com.shlok.ezer.device.DeviceProfiles
import com.shlok.ezer.diag.CrashGuard
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.diag.StartupReport
import com.shlok.ezer.diag.StartupTimer
import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.i18n.ClockFormat
import com.shlok.ezer.i18n.ResourceTexts
import com.shlok.ezer.i18n.UiText
import com.shlok.ezer.media.BitmapImageOps
import com.shlok.ezer.miniapp.NoticeFeedListener
import com.shlok.ezer.settings.DeviceDirectoryStore
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.settings.NetProxyStore
import com.shlok.ezer.settings.PlainData
import com.shlok.ezer.settings.RecoverySettings
import com.shlok.ezer.settings.rememberAppearance
import com.shlok.ezer.takeover.TakeoverHost
import com.shlok.ezer.task.TaskRecovery
import com.shlok.ezer.task.TaskTakeoverHost
import com.shlok.ezer.task.TriggerRuntime
import com.shlok.ezer.task.failureText
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.animationsOff
import com.shlok.ezer.ui.theme.animatorScaleProvider
import com.shlok.ezer.ui.theme.appearanceProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** One step of a start. [automatic] steps start work by themselves and are left out after repeated crashes. */
internal class StartupStep(val name: String, val automatic: Boolean = false, val run: () -> Unit)

/** Runs the steps in their order and measures each. [inCrashLoop] is asked late, because an early step finds it out. */
internal fun runStartup(
    steps: List<StartupStep>,
    timer: StartupTimer = StartupTimer(),
    inCrashLoop: () -> Boolean,
    onSkip: () -> Unit,
    sinceProcessStart: () -> Long,
): StartupReport {
    for (step in steps) {
        if (step.automatic && inCrashLoop()) onSkip() else timer.step(step.name, step.run)
    }
    return timer.finish(sinceProcessStart())
}

/** Everything `EzerApp.onCreate` does, in order. Later steps rely on earlier ones, so a new step needs a reason for its place. */
internal fun EzerApp.startupSteps(): List<StartupStep> = listOf(
    StartupStep("module links") { linkModules() },
    StartupStep("log init") { EzerLog.init(filesDir) },
    StartupStep("crash guard") { CrashGuard.install(this) },
    StartupStep("strict mode") { if (BuildConfig.DEBUG && android.app.Application.getProcessName() == packageName) reportSlowMainThread() },
    StartupStep("image reading") {
        ModelImage.installed = BitmapImageOps
        PhoneOcr.arabicScript = ArabicScriptOcr(this)
    },
    StartupStep("log flush") {
        appScope.launch(Dispatchers.IO) {
            while (true) {
                delay(LOG_FLUSH_MS)
                EzerLog.flush()
            }
        }
    },
    // One-time legacy voice migration before any migrated consumer is initialized; a failure retains legacy behavior.
    StartupStep("legacy voice migration") { runCatching { migrateLegacyVoice(this) } },
    StartupStep("plain data migration") { runCatching { PlainData.migrate(this) } },
    StartupStep("chores") { runStartupChores(appScope, startupChores()) },
    StartupStep("app language") { AppLanguage.applyDefaultLocale(this) },
    StartupStep("texts and overlays") { installTexts() },
    StartupStep("teach recover") { teach.recover() },
    StartupStep("foreground watch") { registerActivityLifecycleCallbacks(foreground) },
    StartupStep("feature flags") { FeatureFlags.get(this) },
    StartupStep("net proxy") {
        NetProxyStore.get(this)
        NetProxy.shared.installSocksAuth()
    },
    StartupStep("web proxy and device profile") {
        appScope.launch(Dispatchers.IO) { runCatching { WebProxy.apply(this@startupSteps) } }
        appScope.launch(Dispatchers.IO) { DeviceProfiles.current }
    },
    StartupStep("capsule") { capsule.start() },
    StartupStep("shell manager") { phone.shellManager.start() },
    StartupStep("phone recovery") { phone.recovery.start() },
    StartupStep("phone data grants") {
        appScope.launch(Dispatchers.IO) { PhoneDataAutoGrant.watch(phone.shellControl.status) { phoneData.grantAll() } }
    },
    StartupStep("restore wish") {
        RestoreWishSync(
            phone.hub, CapsulePrefs.get(this).capsuleModeChanges().map { it == CapsuleMode.Always }, taskState.busy, phone.recoverySettings.consent,
            phone.recovery.accessibility,
        ).start()
    },
    StartupStep("task recovery") { appScope.launch { taskRecovery.recover() } },
    StartupStep("run recovery") {
        val interrupted = runRecovery.recover()
        if (interrupted.isNotEmpty()) EzerLog.w("EzerTask", "${interrupted.size} runs interrupted by process restart")
    },
    StartupStep("channels", automatic = true) { channels.ensureRunning() },
    StartupStep("proactive", automatic = true) { if (FeatureFlags.get(this).proactive()) proactive.start() },
    StartupStep("background upkeep") {
        appScope.launch(Dispatchers.IO) { NoticeFeedListener.sync(this@startupSteps) }
        appScope.launch(Dispatchers.IO) { runCatching { TriggerRuntime.syncTimeZone(this@startupSteps); TriggerRuntime.rearm(this@startupSteps) } }
        appScope.launch(Dispatchers.IO) { runCatching { mcp.writeUsbScript() }.onFailure { EzerLog.w("EzerMcp", "cannot write USB script", it) } }
    },
    StartupStep("runtime preparer") { RuntimePreparer.ensure(this) },
    StartupStep("skills sync") {
        SkillsSync.imported = { memory.skills().importedFiles() }
        appScope.launch {
            val state = SandboxState.get(this@startupSteps)
            state.status.first { it is SandboxStatus.Ready }
            runCatching { SkillsSync.sync(SandboxDirs(this@startupSteps)) { state.status.value is SandboxStatus.Ready } }
        }
    },
)

/** Gives the lower modules what only the app can put together. Comes first: a later step may already use it. */
private fun linkModules() {
    animatorScaleProvider = TaskRecovery::userAnimatorScale
    appearanceProvider = { rememberAppearance() }
    sandboxProxyProvider = { NetProxyStore.get(it).get() }
    recoveryAccessFactory = { RecoverySettings(RecoverySettings.prefs(it)) }
    helperDownloadPolicyFactory = { ctx ->
        HelperDownloadPolicyAccess {
            val p = DeviceDirectoryStore.get(ctx).download()
            HelperDownloadPolicy(p.enabled, p.revision)
        }
    }
    grantedFolderStoreFactory = { DeviceDirectoryStore.get(it) }
}

private fun EzerApp.installTexts() {
    UiText.source = ResourceTexts { AppLanguage.resources(this) }
    FailureTexts.localized = { failureText(it) }
    ScreenAccessibility.splashSkipProvider = { FeatureFlags.get(it).splashSkip() }
    overlayThemeWrapper = { content ->
        EzerTheme(appearance = rememberAppearance(), reduceMotion = animationsOff(this), content = content)
    }
    TakeoverHost.current = TaskTakeoverHost
    ClockFormat.uses24Hour = { DateFormat.is24HourFormat(this) }
}

private fun reportSlowMainThread() {
    android.os.StrictMode.setThreadPolicy(
        android.os.StrictMode.ThreadPolicy.Builder()
            .detectDiskReads()
            .detectDiskWrites()
            .detectNetwork()
            .penaltyLog()
            .build(),
    )
}

private const val LOG_FLUSH_MS = 5 * 60_000L
