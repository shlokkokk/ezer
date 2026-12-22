package com.shlok.ezer.about

import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.shlok.ezer.BuildConfig
import com.shlok.ezer.cap.phone.PhoneServices
import com.shlok.ezer.cap.phone.a11y.AppCopyReader
import com.shlok.ezer.cap.phone.a11y.launchableApps
import com.shlok.ezer.cap.phone.setup.DeveloperSettings
import com.shlok.ezer.cap.phone.setup.PairingChannel
import com.shlok.ezer.cap.phone.shell.ShellService
import com.shlok.ezer.cap.phone.shell.adb.AndroidAdb
import com.shlok.ezer.cap.sandbox.SandboxState
import com.shlok.ezer.core.cap.sandbox.SandboxStatus
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.device.shell.KeyInjection
import com.shlok.ezer.core.device.shell.PairingDiscovery
import com.shlok.ezer.core.device.shell.PermissionCommands
import com.shlok.ezer.core.device.shell.SetupInputs
import com.shlok.ezer.core.device.shell.SetupStep
import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.settings.AccessibilityState
import com.shlok.ezer.settings.SystemStatus
import com.shlok.ezer.settings.chatGptProvider
import com.shlok.ezer.settings.configFor
import com.shlok.ezer.settings.hasKey
import com.shlok.ezer.task.TaskService
import com.shlok.ezer.voice.SpeechChoice
import com.shlok.ezer.voice.SystemSpeech

fun SystemStatus.setupInputs(
    discovery: PairingDiscovery,
    repair: Boolean,
    accessibilitySkipped: Boolean = false,
    confirmed: Set<SetupStep> = emptySet(),
    revisit: SetupStep? = null,
    stalledMs: Long = 0L,
    usbAsked: Boolean = false,
) = SetupInputs(
    developerOptions = developerOptions, wirelessDebugging = wirelessDebugging,
    status = builtinShell, discovery = discovery, notificationsAllowed = notificationsAllowed,
    pairingChannel = pairingChannel, repair = repair,
    usbDebugging = usbDebugging, accessibility = accessibility == AccessibilityState.On,
    accessibilitySkipped = accessibilitySkipped, restrictedSettings = restrictedSettings,
    confirmed = confirmed, revisit = revisit,
    wirelessMissing = wirelessDebuggingMissing, stalledMs = stalledMs, usbAsked = usbAsked,
    restart = helperRestart, developerSettingsMissing = developerSettingsMissing,
)

object DiagnosticsCollector {
    private const val RECENT_RUNS = 3
    private const val RECENT_CRASHES = 5
    private const val RECENT_LOG = 20

    fun collect(context: Context, status: SystemStatus, setup: SetupInputs? = null): DiagnosticsSnapshot {
        val app = context.applicationContext
        val phone = PhoneServices.of(app)
        val inputs = setup ?: status.setupInputs(phone.shellControl.pairingDiscovery.value, phone.pairing.repairing.value)
        return DiagnosticsSnapshot(
            generatedAtMs = System.currentTimeMillis(),
            app = DiagnosticsSnapshot.App(BuildConfig.VERSION_NAME, BuildConfig.GIT_HASH, installer(app), language(app)),
            device = com.shlok.ezer.device.DeviceProfiles.identity.let { d -> DiagnosticsSnapshot.Device(
                d.manufacturer, d.model, d.androidRelease, d.sdk, d.abis,
                sandbox(SandboxState.get(app).status.value),
                rom = com.shlok.ezer.device.DeviceProfiles.current.rom,
            ) },
            setup = inputs,
            phone = DiagnosticsSnapshot.Phone(
                accessibility = status.accessibility,
                wirelessDebuggingSetting = runCatching {
                    Settings.Global.getString(app.contentResolver, DeveloperSettings.ADB_WIFI_ENABLED)?.let { it == "1" }
                }.getOrNull(),
                connect = phone.shellManager.lastConnectCandidates,
                pairingChannels = PairingChannel.IDS.mapNotNull { id -> channel(app, id)?.let { id to it } }.toMap(),
                attentionChannelImportance = channel(app, TaskService.CHANNEL_ATTENTION),
                wifiConnected = wifi(app),
                lastError = phone.shellManager.engine.lastError,
                appCopies = appCopies(app, phone),
                adbKey = adbKey(app),
                appsAfterTask = com.shlok.ezer.task.AppsAfterTaskEnd.lastLine,
                helperLaunchStage = phone.shellManager.lastHelperLaunchStage,
                helperHandoffRejection = phone.hub.lastHandoffRejection,
                keyInjection = KeyInjection.diagnostics(phone.hub.shell.value?.let { runCatching { it.keyInjectState() }.getOrNull() }),
            ),
            recovery = DiagnosticsSnapshot.Recovery(
                consent = phone.recoverySettings.consent.value,
                writeSecureSettings = app.checkSelfPermission(PermissionCommands.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED,
                ignoringBatteryOptimizations = runCatching {
                    app.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(app.packageName)
                }.getOrNull(),
                lastRestore = phone.recoverySettings.lastRestore.value?.name,
                helperRestores = phone.hub.restores.value,
                lastA11yLoss = phone.recoverySettings.lastA11yLoss.value,
                autoFailures = phone.recovery.permissions.autoFailed.value,
                lastRepair = phone.recovery.accessibilityRepair.last.value,
                autoOnBlocked = phone.shellManager.wirelessAutoOn.let { a ->
                    a.blocked.value?.let { b -> b.name + a.refusal?.let { " ($it)" }.orEmpty() }
                },
            ),
            models = models(app),
            runs = runs(app),
            update = UpdateChecker.of(app).state.value.let { u ->
                DiagnosticsSnapshot.Update(u.status.name, u.latest?.version, u.update?.version)
            },
            speech = speech(app),
            crashes = crashes(app),
            crashLoop = com.shlok.ezer.diag.CrashGuard.crashLoop,
            recentLog = com.shlok.ezer.diag.EzerLog.recent().takeLast(RECENT_LOG).also { com.shlok.ezer.diag.EzerLog.flush() },
            startup = com.shlok.ezer.diag.StartupReport.last,
        )
    }

    
    private fun appCopies(app: Context, phone: PhoneServices): String? = runCatching {
        val shell = phone.hub.shell.value ?: return null
        val summary = shell.appCopyUsers()?.getString(ShellService.KEY_COPY_SUMMARY) ?: return null
        val copies = AppCopyReader.read(shell, launchableApps(app.packageManager, app.packageName))
        "$summary; ${copies?.size ?: "?"} app copies"
    }.getOrNull()

    private fun installer(context: Context): String? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
        } else {
            @Suppress("DEPRECATION") context.packageManager.getInstallerPackageName(context.packageName)
        }
    }.getOrNull()

    private fun language(context: Context): String {
        val shown = context.resources.configuration.locales.takeUnless { it.isEmpty }?.get(0)?.toLanguageTag() ?: "?"
        return "${AppLanguage.current(context).name} ($shown)"
    }

    private fun sandbox(s: SandboxStatus): String = when (s) {
        is SandboxStatus.Unsupported -> "Unsupported: ${s.reason}"
        is SandboxStatus.Installing -> "Installing ${s.percent}%"
        is SandboxStatus.Ready -> "Ready"
        is SandboxStatus.Broken -> "Broken: ${s.reason}"
        SandboxStatus.NotInstalled -> "NotInstalled"
    }

    private fun channel(context: Context, id: String): Int? =
        runCatching { context.getSystemService(NotificationManager::class.java).getNotificationChannel(id)?.importance }.getOrNull()

    
    private fun adbKey(context: Context): String? = runCatching {
        val src = AndroidAdb.identities(context)
        src.state.name + (src.problem?.let { " ($it)" } ?: "")
    }.getOrNull()

    private fun wifi(context: Context): Boolean? = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
    }.getOrNull()

    private fun models(app: Context): DiagnosticsSnapshot.Models {
        val store = com.shlok.ezer.settings.ProviderStore.get(app)
        fun role(r: ModelRole) = store.configFor(r)?.let { DiagnosticsSnapshot.RoleModel(it.model, it.baseUrl) }
        val chatGpt = store.chatGptProvider()
        val signIn = com.shlok.ezer.settings.ChatGptSignIns.of(app)
        return DiagnosticsSnapshot.Models(
            providers = store.providers.value.map { DiagnosticsSnapshot.Provider(it.kind.name, it.baseUrl, it.models?.size) },
            main = role(ModelRole.Main),
            vision = role(ModelRole.Vision),
            light = role(ModelRole.Light),
            chatGptSignedIn = chatGpt != null && store.hasKey(chatGpt.id),
            chatGptLastFailure = signIn.lastFailure,
            accountLastFailure = signIn.lastAccountFailure,
        )
    }

    
    private fun speech(app: Context): DiagnosticsSnapshot.Speech? = runCatching {
        val settings = com.shlok.ezer.voice.SpeechSettings.of(app)
        val cap = SystemSpeech.capability(app, settings.systemSilent.value)
        val choice = when (val c = settings.choice.value) {
            SpeechChoice.Auto -> "auto"
            SpeechChoice.System -> "system"
            SpeechChoice.Off -> "off"
            is SpeechChoice.FunAsr -> "funasr-ws @ ${Diagnostics.host(c.url)}"
            is SpeechChoice.Bailian -> "bailian-asr / ${c.model} / ${c.region.name}" + if (c.workspace.isNotEmpty()) " / workspace" else ""
            is SpeechChoice.Provider -> c.model + (com.shlok.ezer.settings.ProviderStore.get(app).providers.value.firstOrNull { it.id == c.providerId }?.let { " @ ${Diagnostics.host(it.baseUrl)}" } ?: " (provider removed)")
        }
        DiagnosticsSnapshot.Speech(
            choice = choice,
            systemAvailable = cap.available,
            onDevice = cap.onDevice,
            silent = settings.systemSilent.value,
            remembered = settings.systemService,
            services = SystemSpeech.services(app).map { svc ->
                val mic = when (com.shlok.ezer.voice.SpeechServiceMic.state(app, svc.component.substringBefore('/'))) {
                    com.shlok.ezer.voice.ServiceMic.Granted -> "granted"
                    com.shlok.ezer.voice.ServiceMic.Missing -> "NOT granted"
                    com.shlok.ezer.voice.ServiceMic.NotRequested -> "not requested"
                    com.shlok.ezer.voice.ServiceMic.Unknown -> "unknown"
                }
                svc.component + (if (svc.open) "" else " (not exported)") + (svc.permission?.let { " needs $it" } ?: "") + ", its own mic permission: $mic"
            },
            defaultService = com.shlok.ezer.voice.SpeechServiceMic.defaultService(app)?.flattenToShortString(),
        )
    }.getOrNull()

    
    private fun crashes(app: Context): List<DiagnosticsSnapshot.Crash> = runCatching {
        com.shlok.ezer.diag.CrashGuard.records(app.applicationContext as android.app.Application).list().take(RECENT_CRASHES).map {
            DiagnosticsSnapshot.Crash(it.atMs, it.kind.id, it.process, it.headline)
        }
    }.getOrDefault(emptyList())

    
    private fun runs(app: Context): List<DiagnosticsSnapshot.Run> = runCatching {
        val store = com.shlok.ezer.record.RunRecordStore.of(app)
        val models = store.list().take(RECENT_RUNS * 2).associate { it.id to it.model }
        store.metrics.recent(RECENT_RUNS).reversed().map { m ->
            DiagnosticsSnapshot.Run(m.startedAtMs, m.outcome, m.failKind, m.judged, m.steps, models[m.runId])
        }
    }.getOrDefault(emptyList())
}
