package com.shlok.ezer

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.shlok.ezer.calls.setupStepsLeft
import com.shlok.ezer.about.ui.AboutCopy
import com.shlok.ezer.ui.settingsOfOtherFeatures
import com.shlok.ezer.about.ui.TrailingValue
import com.shlok.ezer.backup.ui.BackupScreen
import com.shlok.ezer.browser.UserBrowser
import com.shlok.ezer.cap.phone.PhoneServices
import com.shlok.ezer.cap.phone.a11y.ScreenAccessibility
import com.shlok.ezer.contracts.WorkspaceKey
import com.shlok.ezer.capsule.CapsuleMode
import com.shlok.ezer.capsule.CapsulePrefs
import com.shlok.ezer.capsule.CapsuleSetup
import com.shlok.ezer.capsule.ui.CapsuleEntriesScreen
import com.shlok.ezer.capsule.ui.CapsuleScreen
import com.shlok.ezer.channel.ChannelConnectionState
import com.shlok.ezer.channel.needsUser
import com.shlok.ezer.channel.tone
import com.shlok.ezer.core.device.shell.SetupInputs
import com.shlok.ezer.discord.DiscordRuntime
import com.shlok.ezer.discord.ui.DiscordEntryStatus
import com.shlok.ezer.discord.ui.DiscordSettingsScreen
import com.shlok.ezer.files.ui.DeviceDirectoriesScreen
import com.shlok.ezer.mcp.McpRuntime
import com.shlok.ezer.mcp.ui.McpScreen
import com.shlok.ezer.mcp.ui.McpServersScreen
import com.shlok.ezer.memory.MemoryRuntime
import com.shlok.ezer.memory.ui.rememberMemorySummary
import com.shlok.ezer.miniapp.MiniApps
import com.shlok.ezer.plugin.PluginRegistry
import com.shlok.ezer.plugin.ui.PluginsScreen
import com.shlok.ezer.proactive.ProactiveRuntime
import com.shlok.ezer.proactive.ProactiveScreen
import com.shlok.ezer.proactive.ui.ProactiveDiagScreen
import com.shlok.ezer.record.RunRecordStore
import com.shlok.ezer.selfcheck.ui.SelfCheckScreen
import com.shlok.ezer.settings.DeviceAccessSettings
import com.shlok.ezer.settings.DeviceDirectoryStore
import com.shlok.ezer.settings.McpServerStore
import com.shlok.ezer.settings.RecommendedTaskStore
import com.shlok.ezer.settings.SystemStatus
import com.shlok.ezer.settings.ui.Fix
import com.shlok.ezer.settings.ui.SettingsRowSummaries
import com.shlok.ezer.settings.ui.SettingsSlots
import com.shlok.ezer.settings.ui.countConnectedChannels
import com.shlok.ezer.slack.SlackRuntime
import com.shlok.ezer.slack.ui.SlackEntryStatus
import com.shlok.ezer.slack.ui.SlackSettingsScreen
import com.shlok.ezer.task.ui.RecommendedTasksScreen
import com.shlok.ezer.task.ui.RunStatsScreen
import com.shlok.ezer.task.ui.ScreenOffGroup
import com.shlok.ezer.task.ui.TraceSettingsRows
import com.shlok.ezer.telegram.TelegramRuntime
import com.shlok.ezer.telegram.ui.TelegramEntryStatus
import com.shlok.ezer.telegram.ui.TelegramSettingsScreen
import com.shlok.ezer.ui.components.StatusPill
import com.shlok.ezer.ui.openInBrowser
import com.shlok.ezer.ui.terminal.TerminalLauncher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalContext
import com.shlok.ezer.about.ui.DiagnosticsSheet
import com.shlok.ezer.assistant.ui.AssistantRoleRow
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.capsule
import com.shlok.ezer.strings.settings

@Composable
internal fun rememberEzerSettingsSlots(
    context: Context,
    onFix: (Fix) -> Unit,
): SettingsSlots = remember(context) {
    SettingsSlots(
        screenOff = { onOpenPermission ->
            ScreenOffGroup(DeviceAccessSettings.of(context), onOpenPermission)
        },
        recommendations = { onSlotBack, onUse ->
            RecommendedTasksScreen(
                remember { RecommendedTaskStore.of(context) },
                onBack = onSlotBack,
                onUse = onUse,
            )
        },
        capsule = { onSlotBack, onOpenEntries ->
            val prefs = remember { CapsulePrefs.get(context) }
            val mode by remember(prefs) { prefs.capsuleModeChanges() }.collectAsStateWithLifecycle(prefs.capsuleMode())
            var idleOpacity by remember { mutableStateOf(prefs.capsuleIdleOpacity()) }
            var cardScale by remember { mutableStateOf(prefs.capsuleCardScale()) }
            CapsuleScreen(
                mode,
                onMode = {
                    prefs.setCapsuleMode(it)
                    if (CapsuleSetup.needsAccessibility(
                            it,
                            ScreenAccessibility.instance.value != null,
                        )
                    ) onFix(Fix.OpenAccessibility)
                },
                onBack = onSlotBack,
                idleOpacity = idleOpacity,
                onIdleOpacity = { prefs.setCapsuleIdleOpacity(it); idleOpacity = it },
                cardScale = cardScale,
                onCardScale = { prefs.setCapsuleCardScale(it); cardScale = it },
                onOpenEntries = onOpenEntries,
            )
        },
        handsFree = { AssistantRoleRow(); com.shlok.ezer.wake.WakeRow() },
        capsuleEntries = { onSlotBack ->
            CapsuleEntriesScreen(onBack = onSlotBack)
        },
        proactive = { onSlotBack, onOpenPermission ->
            ProactiveScreen(onBack = onSlotBack, onOpenPermission = onOpenPermission)
        },
        proactiveDiag = { onSlotBack ->
            ProactiveDiagScreen(onBack = onSlotBack)
        },
        runStats = { onSlotBack ->
            RunStatsScreen(remember { RunRecordStore.of(context).metrics }, onBack = onSlotBack)
        },
        computerAccess = { onSlotBack, onOpenConv ->
            McpScreen(McpRuntime.of(context), onBack = onSlotBack, onOpenConversation = onOpenConv)
        },
        mcpServers = { onSlotBack ->
            McpServersScreen(McpServerStore.of(context), onBack = onSlotBack)
        },
        telegram = { onSlotBack ->
            TelegramSettingsScreen(TelegramRuntime.of(context), onBack = onSlotBack)
        },
        discord = { onSlotBack ->
            DiscordSettingsScreen(DiscordRuntime.of(context), onBack = onSlotBack)
        },
        slack = { onSlotBack ->
            SlackSettingsScreen(SlackRuntime.of(context), onBack = onSlotBack)
        },
        selfCheck = { status, onSlotBack ->
            SelfCheckScreen(status, onBack = onSlotBack)
        },
        developerTraceRows = {
            TraceSettingsRows()
        },
        rowSummaries = { updateVersion, versionName ->
            val telegram = remember { TelegramRuntime.of(context) }
            val telegramState by telegram.state.collectAsStateWithLifecycle()
            val telegramBound = telegram.store.account() != null
            val discord = remember { DiscordRuntime.of(context) }
            val discordState by discord.state.collectAsStateWithLifecycle()
            val slack = remember { SlackRuntime.of(context) }
            val slackState by slack.state.collectAsStateWithLifecycle()
            val connectedChannels = countConnectedChannels(
                telegramConnected = telegramState is ChannelConnectionState.Connected,
                discordConnected = discordState is ChannelConnectionState.Connected,
                slackConnected = slackState is ChannelConnectionState.Connected,
            )
            val discordAccount by discord.account.collectAsStateWithLifecycle()
            val slackAccount by slack.account.collectAsStateWithLifecycle()
            val capsulePrefs = remember { CapsulePrefs.get(context) }
            val capsuleMode by remember(capsulePrefs) { capsulePrefs.capsuleModeChanges() }
                .collectAsStateWithLifecycle(capsulePrefs.capsuleMode())
            val capsuleLabel = when (capsuleMode) {
                CapsuleMode.Off -> S.settings.stateTurnedOff
                CapsuleMode.DuringTasks -> S.capsule.modeTasks
                CapsuleMode.Always -> S.capsule.modeAlways
            }
            val mcp = remember { McpRuntime.of(context) }
            val mcpNetworkOn by mcp.settings.enabled.collectAsStateWithLifecycle()
            val mcpUsbOn by mcp.usb.enabled.collectAsStateWithLifecycle()
            val relayConfig by mcp.relaySettings.config.collectAsStateWithLifecycle()
            val tailscaleConfig by mcp.tailscaleSettings.config.collectAsStateWithLifecycle()
            val mcpOn = mcpNetworkOn || mcpUsbOn || remember(relayConfig, tailscaleConfig) { mcp.remoteOn }
            val mcpClients by mcp.oauth.clients.collectAsStateWithLifecycle()
            val mcpTokenClients by mcp.tokenClients.clients.collectAsStateWithLifecycle()
            val mcpServerList = McpServerStore.of(context).servers.collectAsStateWithLifecycle().value
            val notices = remember { ProactiveRuntime.of(context) }
            val readNotices by notices.enabled.collectAsStateWithLifecycle()
            val noticesConnected by notices.isConnected.collectAsStateWithLifecycle()
            var noticesAllowed by remember { mutableStateOf(notices.authorized()) }
            LifecycleResumeEffect(noticesConnected) {
                noticesAllowed = notices.authorized()
                onPauseOrDispose {}
            }
            val calls = remember { com.shlok.ezer.calls.CallRuntime.of(context) }
            val callConfig by calls.settings.state.collectAsStateWithLifecycle()
            val callState by calls.state.collectAsStateWithLifecycle()
            var resumes by remember { mutableIntStateOf(0) }
            LifecycleResumeEffect(Unit) { resumes++; onPauseOrDispose {} }
            var callStepsLeft by remember { mutableIntStateOf(0) }
            LaunchedEffect(callConfig, callState.prepared, callState.shellConnected, resumes) {
                val left = calls.setupStepsLeft()
                // Right after the start phone control is still connecting. That is not a problem yet.
                if (left > callStepsLeft) kotlinx.coroutines.delay(3_000)
                callStepsLeft = left
            }
            val wakeBlocked = remember(resumes) { com.shlok.ezer.wake.wakeBlocked(context) }
            val memSummary = rememberMemorySummary(remember { MemoryRuntime.of(context) }).value
            val plugins by remember { PluginRegistry.of(context) }.plugins.collectAsStateWithLifecycle()
            SettingsRowSummaries(
                pluginsCount = plugins.size,
                connectedChannels = connectedChannels,
                channelsAsking = listOfNotNull(
                    S.design.telegramTitle.takeIf { telegramState.needsUser(telegramBound) },
                    S.design.discordTitle.takeIf { discordState.needsUser(discordAccount != null) },
                    S.design.slackTitle.takeIf { slackState.needsUser(slackAccount != null, forGood = SlackRuntime.SOCKET_DISABLED) },
                ),
                hasDiscord = true,
                hasSlack = true,
                telegramBadge = { TelegramEntryStatus(telegramState, telegramBound) },
                discordBadge = { StatusPill(DiscordEntryStatus(discord), discordState.tone(discordAccount != null)) },
                slackBadge = { StatusPill(SlackEntryStatus(slack), slackState.tone(slackAccount != null)) },
                readNotices = readNotices,
                noticesBlocked = readNotices && !noticesAllowed,
                callsOn = callConfig.enabled,
                callStepsLeft = callStepsLeft,
                wakeBlocked = wakeBlocked,
                computerAccess = mcpOn,
                connectedAis = mcpClients.size + mcpTokenClients.size,
                mcpServersCount = mcpServerList.size,
                memoryCount = memSummary?.memories,
                skillsCount = memSummary?.skills,
                capsuleModeLabel = capsuleLabel,
                aboutTrailing = { TrailingValue(AboutCopy.settingsValue(updateVersion, versionName)) },
            )
        },
        onMiniAppSelfTest = {
            val miniApps = MiniApps.get(context)
            val fails = withContext(Dispatchers.IO) { miniApps.selfTest() } + miniApps.probeSelfTest()
            android.util.Log.i("MiniApps", "self-test: ${if (fails.isEmpty()) "passed" else fails.joinToString(" | ")}")
            fails
        },
        plugins = { onSlotBack, envVarCount, onOpenEnvVars ->
            PluginsScreen(PluginRegistry.of(context), onBack = onSlotBack, envVarCount = envVarCount, onOpenEnvVars = onOpenEnvVars)
        },
        deviceDirectories = { onSlotBack ->
            DeviceDirectoriesScreen(DeviceDirectoryStore.get(context), remember { PhoneServices.of(context).hub }, onBack = onSlotBack)
        },
        backup = { onSlotBack ->
            BackupScreen(onBack = onSlotBack, exportAll = { com.shlok.ezer.export.ExportAllSection() }, clearWebData = {
                UserBrowser.of(context).clearBrowsingData(history = false, siteData = true, cache = true)
            })
        },
        onOpenTerminal = { w ->
            val pid = w.projectId
            val cid = w.conversationId
            if (pid != null) TerminalLauncher.openWorkspace(context, WorkspaceKey.Project(pid), w.title)
            else if (cid != null) TerminalLauncher.open(context, cid, w.title)
        },
        grantNoticeAccess = {
            ProactiveRuntime.of(context).grantViaHelper()
            ProactiveRuntime.of(context).authorized()
        },
        onOpenUrl = { url -> openInBrowser(context, url) },
        search = settingsOfOtherFeatures,
    )
}

@Composable
internal fun PhoneSetupDiagnostics(status: SystemStatus, inputs: SetupInputs, onDismiss: () -> Unit) {
    val context = LocalContext.current
    DiagnosticsSheet(load = { renderDiagnostics(context, status, inputs) }, onDismiss = onDismiss)
}
