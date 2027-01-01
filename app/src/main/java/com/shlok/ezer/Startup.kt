package com.shlok.ezer

import android.content.Context
import android.text.format.DateFormat
import com.shlok.ezer.cap.appactions.AndroidAppActions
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
import com.shlok.ezer.core.engine.agent.end.FailureTexts
import com.shlok.ezer.core.engine.net.NetProxy
import com.shlok.ezer.core.sandbox.SandboxStatus
import com.shlok.ezer.core.engine.screen.sight.ModelImage
import com.shlok.ezer.device.DeviceProfiles
import com.shlok.ezer.diag.AppHistory
import com.shlok.ezer.diag.CrashGuard
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.diag.FreezeWatch
import com.shlok.ezer.diag.LogRedaction
import com.shlok.ezer.diag.LogZip
import com.shlok.ezer.diag.StartupReport
import com.shlok.ezer.diag.StartupTimer
import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.i18n.ClockFormat
import com.shlok.ezer.i18n.LanguagePacks
import com.shlok.ezer.media.BitmapImageOps
import com.shlok.ezer.miniapp.NoticeFeedListener
import com.shlok.ezer.platform.TouchFeedback
import com.shlok.ezer.settings.DeviceDirectoryStore
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.settings.NetProxyStore
import com.shlok.ezer.settings.PlainData
import com.shlok.ezer.settings.RecoverySettings
import com.shlok.ezer.settings.rememberAppearance
import com.shlok.ezer.settings.ui.language.TranslationWork
import com.shlok.ezer.strings.Strings
import com.shlok.ezer.takeover.TakeoverHost
import com.shlok.ezer.task.TaskRecovery
import com.shlok.ezer.task.TaskService
import com.shlok.ezer.task.TaskTakeoverHost
import com.shlok.ezer.task.TriggerRuntime
import com.shlok.ezer.task.failureText
import com.shlok.ezer.ui.components.TapRecorder
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.animationsOff
import com.shlok.ezer.ui.theme.animatorScaleProvider
import com.shlok.ezer.ui.theme.appearanceProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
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
    StartupStep("module links") { linkModules(this) },
    StartupStep("log init") {
        EzerLog.detailed = BuildConfig.RECORDER
        EzerLog.init(filesDir)
    },
    StartupStep("crash guard") { CrashGuard.install(this) { if (BuildConfig.RECORDER) keepLogOutside() } },
    StartupStep("app history") { startHistory() },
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
    StartupStep("leak watch") { watchLeaks() },
    // One-time legacy voice migration before any migrated consumer is initialized; a failure retains legacy behavior.
    StartupStep("legacy voice migration") { runCatching { migrateLegacyVoice(this) } },
    StartupStep("plain data migration") { runCatching { PlainData.migrate(this) } },
    StartupStep("chores") { runStartupChores(appScope, startupChores()) },
    StartupStep("app language") {
        AppLanguage.applyDefaultLocale(this)
        // Quick when the pack was checked before. After an update of the app it is checked again, and until then the texts are English.
        if (LanguagePacks.showQuick(this)) appScope.launch(Dispatchers.IO) { LanguagePacks.show(this@startupSteps) }
        Strings.call(personas.assistant.value)
        appScope.launch { personas.assistant.collect(Strings::call) }
        // Android keeps the names of the notification settings, so they have to be told again.
        appScope.launch { Strings.changes.drop(1).collect { TaskService.ensureChannels(this@startupSteps) } }
    },
    StartupStep("texts and overlays") { installTexts() },
    StartupStep("home screen") { homeScreen.start(appScope) },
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
        appScope.launch(Dispatchers.IO) { PhoneDataAutoGrant.watch(phone.shellControl.status) {
            com.shlok.ezer.settings.AutoPermissions.of(this@startupSteps) { com.shlok.ezer.cap.phone.setup.runViaHelper(this@startupSteps, it) }.run()
            phoneData.grantAll(); AndroidAppActions.of(this@startupSteps)?.index()
        } }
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
    StartupStep("translation", automatic = true) { appScope.launch(Dispatchers.IO) { TranslationWork.of(this@startupSteps).resume() } },
    StartupStep("background upkeep") {
        appScope.launch(Dispatchers.IO) { automaticUpdates.planAhead() }
        appScope.launch(Dispatchers.IO) { NoticeFeedListener.sync(this@startupSteps) }
        appScope.launch(Dispatchers.IO) { runCatching { TriggerRuntime.syncTimeZone(this@startupSteps); TriggerRuntime.rearm(this@startupSteps); com.shlok.ezer.task.showOpenPeople(this@startupSteps) } }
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
private fun linkModules(context: Context) {
    animatorScaleProvider = TaskRecovery::userAnimatorScale
    TouchFeedback.enabled = FeatureFlags.get(context)::touchFeedback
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
    FailureTexts.localized = { failureText(it) }
    ScreenAccessibility.splashSkipProvider = { FeatureFlags.get(it).splashSkip() }
    overlayThemeWrapper = { content ->
        EzerTheme(appearance = rememberAppearance(), reduceMotion = animationsOff(this), content = content)
    }
    TakeoverHost.current = TaskTakeoverHost
    ClockFormat.uses24Hour = { DateFormat.is24HourFormat(this) }
}

/** What a later look at the log needs to know: the version, the pages, tasks, memory and freezes. */
private fun EzerApp.startHistory() {
    EzerLog.i(
        AppHistory.TAG,
        "started ${BuildConfig.VERSION_NAME} (${BuildConfig.GIT_HASH}) on ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE}, process ${android.os.Process.myPid()}",
    )
    AppHistory().let { registerActivityLifecycleCallbacks(it); registerComponentCallbacks(it) }
    val freezes = FreezeWatch()
    appScope.launch {
        foreground.visible.drop(1).collect { visible ->
            EzerLog.i(AppHistory.TAG, "${if (visible) "in front" else "in the background"}, ${AppHistory.memory()}")
            if (visible) freezes.start() else freezes.stop()
        }
    }
    appScope.launch { taskState.busy.drop(1).collect { EzerLog.i(AppHistory.TAG, "${if (it) "a task runs" else "no task runs"}, ${AppHistory.memory()}") } }
    if (BuildConfig.RECORDER) {
        registerActivityLifecycleCallbacks(TapRecorder)
        com.shlok.ezer.cap.phone.a11y.OverlayHost.touchRecorder = { window -> TapRecorder.Touches { window }::on }
        appScope.launch(Dispatchers.IO) { com.shlok.ezer.diag.SettingChanges.watch(this@startHistory) }
        LogZip.extras = { zip ->
            com.shlok.ezer.cap.phone.watch.SystemLines.latest(com.shlok.ezer.cap.phone.PhoneServices.of(this).sharedShell).takeIf { it.isNotEmpty() }
                ?.let { LogZip.text(zip, "logs/android.txt", LogRedaction.sanitize(it)) }
            com.shlok.ezer.task.RecentRuns.add(zip, runRecords, detailedTraces.store, java.io.File(cacheDir, "log-runs"))
        }
        appScope.launch(Dispatchers.IO) { keepLogOutside() }
    }
}

/**
 * Test builds only: after a crash the log also lies in `Android/data/<package>/files/logs`, where a computer can read it over USB.
 * So it can be sent even when Ezer no longer opens.
 */
private fun EzerApp.keepLogOutside() {
    val crashes = CrashGuard.records(this).list()
    val copy = java.io.File(getExternalFilesDir(EzerLog.DIR) ?: return, "ezer-log.zip")
    if (crashes.isEmpty() || crashes.first().atMs <= copy.lastModified()) return
    copy.outputStream().use { LogZip.write(it, null, EzerLog.files(), crashes.map { c -> c.file }, full = false) }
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
