package com.shlok.ezer

import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.capsule.handIn
import android.app.Application
import android.content.ComponentCallbacks2
import android.util.Log
import com.shlok.ezer.R
import com.shlok.ezer.voice.ondevice.OnDeviceEngines
import com.shlok.ezer.cap.phone.PhoneServices
import com.shlok.ezer.cap.sandbox.AndroidSandbox
import com.shlok.ezer.cap.sandbox.RuntimePreparer
import com.shlok.ezer.cap.sandbox.SandboxDirs
import com.shlok.ezer.cap.sandbox.SandboxOwner
import com.shlok.ezer.cap.sandbox.SandboxState
import com.shlok.ezer.cap.sandbox.SkillsSync
import com.shlok.ezer.cap.sandbox.WorkspaceKey
import com.shlok.ezer.cap.web.SiteRegistry
import com.shlok.ezer.cap.web.WebOwner
import com.shlok.ezer.cap.web.cdp.WebDevtools
import com.shlok.ezer.capsule.AppForeground
import com.shlok.ezer.capsule.CapsuleController
import com.shlok.ezer.chat.ConversationDeleter
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.chat.ProjectDeleter
import com.shlok.ezer.chat.ProjectEnvStore
import com.shlok.ezer.chat.ProjectStore
import com.shlok.ezer.chat.SharedDraftStore
import com.shlok.ezer.channel.ownerTargets
import com.shlok.ezer.chat.WorkspaceResolver
import com.shlok.ezer.frontdesk.DeskRegistry
import com.shlok.ezer.platform.AppLabels
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.cap.sandbox.SandboxStatus
import com.shlok.ezer.core.run.Outbox
import com.shlok.ezer.core.run.RunStore
import com.shlok.ezer.core.model.usage.UsageLedger
import com.shlok.ezer.core.workspace.SandboxTree
import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.i18n.ResourceTexts
import com.shlok.ezer.i18n.UiText
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.memory.MemoryRuntime
import com.shlok.ezer.record.DetailedTraces
import com.shlok.ezer.record.RunRecordStore
import com.shlok.ezer.knowledge.FileRouteStore
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.proactiveTarget
import com.shlok.ezer.settings.proactiveTargeted
import com.shlok.ezer.task.FileChildRunStore
import com.shlok.ezer.task.FileOutboxStore
import com.shlok.ezer.task.FileRunStateStore
import com.shlok.ezer.task.LocalChannel
import com.shlok.ezer.task.RemoteTaskHub
import com.shlok.ezer.task.ResourceScheduler
import com.shlok.ezer.task.RunRecovery
import com.shlok.ezer.contracts.TaskControl
import com.shlok.ezer.task.TaskCenterState
import com.shlok.ezer.task.TaskControlImpl
import com.shlok.ezer.task.TaskEnvironment
import com.shlok.ezer.task.TaskRecovery
import com.shlok.ezer.task.TaskService
import com.shlok.ezer.task.TriggerOutcomes
import com.shlok.ezer.task.TriggerRuntime
import com.shlok.ezer.teach.TeachRuntime
import com.shlok.ezer.chat.ui.ChatViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class EzerApp : Application(), WebOwner, SandboxOwner, TaskEnvironment.Owner, PhoneServices.Owner,
    MemoryRuntime.Owner, ProviderStore.Owner, FileRouteStore.Owner, TaskRecovery.Owner,
    com.shlok.ezer.settings.VoiceSettings.Owner,
    com.shlok.ezer.proactive.ProactiveRuntime.Owner,
    RunRecordStore.Owner,
    com.shlok.ezer.channel.RemoteChannels.Owner,
    TaskCenterState.Owner,
    com.shlok.ezer.settings.AppAccessStore.Owner,
    RemoteTaskHub.Owner,
    com.shlok.ezer.calls.CallRuntime.Owner,
    com.shlok.ezer.mcp.McpRuntime.Owner,
    DetailedTraces.Owner,
    SharedDraftStore.Owner,
    ConversationStore.Owner,
    RunRecovery.Owner,
    com.shlok.ezer.chat.UserScreenFiles.Owner,
    com.shlok.ezer.self.SelfUi.Owner,
    com.shlok.ezer.settings.McpServerStore.Owner,
    TeachRuntime.Owner,
    WorkspaceResolver.Owner,
    com.shlok.ezer.task.FollowUpQueue.Owner,
    com.shlok.ezer.voice.VoiceInput.Owner,
    com.shlok.ezer.settings.PersonaStore.Owner,
    com.shlok.ezer.telegram.TelegramRuntime.Owner,
    com.shlok.ezer.discord.DiscordRuntime.Owner,
    com.shlok.ezer.slack.SlackRuntime.Owner,
    ChatViewModel.Owner,
    ProjectEnvStore.Owner,
    com.shlok.ezer.settings.ChatGptSignIns.Owner,
    com.shlok.ezer.settings.RecommendedTaskStore.Owner,
    FileChildRunStore.Owner,
    com.shlok.ezer.voice.SpeechSettings.Owner,
    com.shlok.ezer.task.OutboxOwner,
    com.shlok.ezer.task.RunStoreOwner,
    ProjectStore.Owner,
    com.shlok.ezer.voice.VoicePlayer.Owner,
    com.shlok.ezer.plugin.PluginRegistry.Owner,
    com.shlok.ezer.about.UpdateMirrorStore.Owner,
    com.shlok.ezer.about.ApkUpdater.Owner,
    com.shlok.ezer.about.AutomaticUpdates.Owner,
    com.shlok.ezer.calls.OwnerQuestions.Owner,
    com.shlok.ezer.cap.phonedata.AndroidPhoneData.Owner,
    com.shlok.ezer.device.AndroidDeviceAccess.Owner,
    com.shlok.ezer.settings.DeviceAccessSettings.Owner,
    com.shlok.ezer.contracts.WorkspaceLookup.Owner,
    com.shlok.ezer.contracts.ConversationOps.Owner,
    com.shlok.ezer.contracts.AppAccessControl.Owner,
    com.shlok.ezer.contracts.ActiveNotificationsOwner,
    com.shlok.ezer.contracts.WorkspaceEnvOwner,
    com.shlok.ezer.terminal.TerminalHub.Owner,
    com.shlok.ezer.contracts.SelfPortOwner,
    com.shlok.ezer.contracts.CapsuleShowingOwner,
    com.shlok.ezer.contracts.DeskReportingOwner,
    com.shlok.ezer.contracts.PhoneCallPortOwner,
    com.shlok.ezer.contracts.ProactiveNoticeOwner,
    com.shlok.ezer.contracts.TeachBlockOwner,
    com.shlok.ezer.contracts.CapsuleControlOwner,
    com.shlok.ezer.contracts.AppScopeOwner,
    com.shlok.ezer.contracts.AppStartupOwner,
    com.shlok.ezer.about.UpdateChecker.Owner,
    com.shlok.ezer.frontdesk.ExternalDeskEntry.Owner,
    com.shlok.ezer.task.ResourceScheduler.Owner,
    com.shlok.ezer.settings.UsageOwner,
    com.shlok.ezer.contracts.AppLaunchPort.Owner,
    com.shlok.ezer.contracts.McpResultStoreFactory.Owner,
    com.shlok.ezer.contracts.PluginTaskAccess.Owner,
    com.shlok.ezer.contracts.ChannelTaskAccess.Owner,
    com.shlok.ezer.contracts.CapsuleModeAccess.Owner,
    com.shlok.ezer.contracts.SystemPermissionAccess.Owner,
    com.shlok.ezer.contracts.TaskNotificationChannels.Owner,
    com.shlok.ezer.contracts.BrowserLoanAccess.Owner,
    com.shlok.ezer.contracts.MiniAppsAccess.Owner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val channelTaskAccess: com.shlok.ezer.contracts.ChannelTaskAccess by lazy {
        object : com.shlok.ezer.contracts.ChannelTaskAccess {
            private val channels get() = com.shlok.ezer.channel.RemoteChannels.of(this@EzerApp)

            override fun firstOwnerTarget() =
                channels.ownerTargets(
                    com.shlok.ezer.channel.ChannelActivity.lastActive(this@EzerApp),
                ).firstOrNull()

            override fun unlockCheck(channelId: String) = channels.unlockCheck(channelId)

            override fun isOwnerSender(peer: com.shlok.ezer.core.run.ChannelPeer) =
                channels.runtimeFor(peer.channelId)?.isOwnerSender(peer) == true

            override fun allowsPhoneTasks(peer: com.shlok.ezer.core.run.ChannelPeer) =
                channels.runtimeFor(peer.channelId)?.allowsPhoneTasks(peer) == true

            override fun channelFor(channelId: String) = channels.channelFor(channelId)

            override fun ownerPort(runKey: String) =
                com.shlok.ezer.channel.AndroidChannelOwnerPort(this@EzerApp, runKey).takeIf { it.channels().isNotEmpty() }

            override fun pushToOwnerChannel(
                context: android.content.Context,
                key: String,
                text: String,
                peer: com.shlok.ezer.core.run.ChannelPeer?,
            ) {
                com.shlok.ezer.channel.pushToOwnerChannel(context, key, text, peer)
            }
        }
    }

    override val pluginTaskAccess: com.shlok.ezer.contracts.PluginTaskAccess by lazy {
        object : com.shlok.ezer.contracts.PluginTaskAccess {
            private val plugins get() = com.shlok.ezer.plugin.PluginRegistry.of(this@EzerApp)
            private val env get() = com.shlok.ezer.settings.EnvVarStore.get(this@EzerApp)

            override fun skillsSnapshot() = plugins.skillsSnapshot()

            override fun toolSpecs() = plugins.toolSpecs()

            override fun scriptRunner() = com.shlok.ezer.plugin.PluginScriptRunner(envProvider = { env.all() })

            override fun promptTransform(modelName: () -> String): suspend (String) -> String {
                val hook = com.shlok.ezer.plugin.PluginPromptHook(plugins, scriptRunner(), modelName, { env.all() })
                return { hook.transform(it) }
            }
        }
    }

    override val appLaunchPort: com.shlok.ezer.contracts.AppLaunchPort by lazy {
        object : com.shlok.ezer.contracts.AppLaunchPort {
            override val isForeground: Boolean get() = com.shlok.ezer.ui.MainActivity.foreground
            override fun openConversationIntent(threadId: String?): android.content.Intent =
                android.content.Intent(this@EzerApp, com.shlok.ezer.ui.MainActivity::class.java)
                    .addFlags(
                        android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                            android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP,
                    )
                    .apply {
                        if (threadId != null) {
                            setIdentifier(threadId).putExtra(com.shlok.ezer.ui.MainActivity.EXTRA_OPEN_CONVERSATION, threadId)
                        }
                    }
        }
    }

    override val mcpResultStoreFactory: com.shlok.ezer.contracts.McpResultStoreFactory by lazy {
        object : com.shlok.ezer.contracts.McpResultStoreFactory {
            override fun open(workspaceKeyWire: String): com.shlok.ezer.core.cap.mcp.McpResultStore =
                com.shlok.ezer.mcp.ConversationMcpResultStore(
                    com.shlok.ezer.cap.sandbox.SandboxDirs(this@EzerApp),
                    com.shlok.ezer.cap.sandbox.WorkspaceKey.parse(workspaceKeyWire),
                )
        }
    }

<<<<<<< HEAD
    override fun ensureTaskChannels() = com.shlok.ezer.task.TaskService.ensureChannels(this)

    override val capsuleModeAccess: com.shlok.ezer.contracts.CapsuleModeAccess
        get() = com.shlok.ezer.capsule.CapsulePrefs.get(this)

    override val systemPermissionAccess: com.shlok.ezer.contracts.SystemPermissionAccess by lazy {
        object : com.shlok.ezer.contracts.SystemPermissionAccess {
            override fun callsEnabled(): Boolean = com.shlok.ezer.calls.CallRuntime.of(this@EzerApp).settings.state.value.enabled
            override fun proactiveEnabled(): Boolean = com.shlok.ezer.proactive.ProactiveRuntime.of(this@EzerApp).enabled.value
            override fun proactiveAuthorized(): Boolean = com.shlok.ezer.proactive.ProactiveRuntime.of(this@EzerApp).authorized()
            override fun canScheduleExactAlarms(): Boolean = com.shlok.ezer.task.TriggerRuntime.canScheduleExactly(this@EzerApp)
=======
    override val browserLoans: com.shlok.ezer.contracts.BrowserLoanAccess by lazy {
        object : com.shlok.ezer.contracts.BrowserLoanAccess {
            private val loans = java.util.WeakHashMap<com.shlok.ezer.contracts.BrowserLoanAccess.LoanHandle, com.shlok.ezer.browser.PageLoans.Loan<com.shlok.ezer.cap.web.WebTab>>()

            override fun claim(conversationId: String, key: String): com.shlok.ezer.contracts.BrowserLoanAccess.LoanHandle? {
                val loan = com.shlok.ezer.browser.UserBrowser.existing()?.claim(conversationId, key) ?: return null
                val handle = object : com.shlok.ezer.contracts.BrowserLoanAccess.LoanHandle {
                    override val touches: Int get() = loan.touches
                }
                loans[handle] = loan
                return handle
            }

            @Suppress("UNCHECKED_CAST")
            override fun <T> bind(loan: com.shlok.ezer.contracts.BrowserLoanAccess.LoanHandle, borrower: com.shlok.ezer.contracts.BrowserLoanAccess.Borrower<T>) {
                val real = loans[loan] ?: return
                com.shlok.ezer.browser.UserBrowser.existing()?.loans?.bind(
                    real,
                    object : com.shlok.ezer.browser.PageLoans.Borrower<com.shlok.ezer.cap.web.WebTab> {
                        override fun take(tab: com.shlok.ezer.cap.web.WebTab) = borrower.take(tab as T)
                        override fun giveBack(tab: com.shlok.ezer.cap.web.WebTab) = borrower.giveBack(tab as T)
                        override fun swap(prev: com.shlok.ezer.cap.web.WebTab, next: com.shlok.ezer.cap.web.WebTab) = borrower.swap(prev as T, next as T)
                        override fun adopt(tab: com.shlok.ezer.cap.web.WebTab) = borrower.adopt(tab as T)
                        override fun touched() = borrower.touched()
                    },
                )
            }

            override fun end(key: String) {
                com.shlok.ezer.browser.UserBrowser.existing()?.loans?.end(key)
            }
        }
    }

    override val miniAppsAccess: com.shlok.ezer.contracts.MiniAppsAccess by lazy {
        object : com.shlok.ezer.contracts.MiniAppsAccess {
            override fun indexWanted(origin: com.shlok.ezer.core.run.RunOrigin, scope: String?, conditionCheck: Boolean): Boolean =
                com.shlok.ezer.miniapp.MiniApps.indexWanted(origin, scope, conditionCheck)

            override fun index(task: String, conversationId: String, scope: String?): String? =
                com.shlok.ezer.miniapp.MiniApps.get(this@EzerApp).index(task, conversationId, scope)

            override fun toolsWanted(conditionCheck: Boolean): Boolean =
                com.shlok.ezer.miniapp.MiniApps.toolsWanted(conditionCheck)

            override fun taskPort(onMark: (com.shlok.ezer.core.miniapp.MiniAppMark) -> Unit): com.shlok.ezer.core.miniapp.MiniAppPort =
                com.shlok.ezer.miniapp.MiniApps.get(this@EzerApp).taskPort(onMark)

            override fun feedRunTitle(appId: String, goal: String): String? =
                com.shlok.ezer.miniapp.MiniApps.get(this@EzerApp).feedRunTitle(appId, goal)
>>>>>>> 01cc734 (refactor(r17.5): cut task -> design, feature:browser, and feature:miniapp)
        }
    }

    
    override val appScope: CoroutineScope get() = scope

    
    override val phone: PhoneServices by lazy { PhoneServices(this) }

    
    override val webDevtools: WebDevtools by lazy { WebDevtools(phone.hub::openDevtoolsSocket) }

    
    override val resources = ResourceScheduler()
    override val detailedTraces by lazy { DetailedTraces(this) }

    
    override val runRecords: RunRecordStore by lazy { RunRecordStore(this) }

    override val remoteTasks by lazy { RemoteTaskHub(this) }

    
    private val callRuntime = lazy { com.shlok.ezer.calls.CallRuntime(this) }
    override val calls by callRuntime
    internal val runningCalls get() = if (callRuntime.isInitialized()) calls else null
    val callPort by lazy { com.shlok.ezer.calls.AndroidPhoneCallPort(calls) }

    override fun activeCallPortOrNull(): com.shlok.ezer.core.calls.PhoneCallPort? =
        if (calls.settings.state.value.enabled) callPort else null

    override fun noticeSource(): com.shlok.ezer.core.proactive.NoticeSource? =
        proactive.noticeSource()

    override fun teachingBlocksTasks(): Boolean =
        teachReady && teach.blocksTasks()

    
    override val phoneData by lazy {
        val phone = com.shlok.ezer.cap.phone.PhoneServices.of(this)
        com.shlok.ezer.cap.phonedata.AndroidPhoneData(this, { phone.shellManager.commandRunner }, { phone.hub.shell.value })
    }

    
    val remoteCompanion by lazy {
        com.shlok.ezer.chat.RemoteConversationReader(conversations) {
            taskState.runs.value.map {
                com.shlok.ezer.core.remote.RemoteRunningView.of(it.conversationId, it.shownGoal, it.state.value, it.runId.value)
            }
        }
    }


    /** Telegram Bot channel: encrypted token, long-polling monitor, and Channel adapter. */
    override val telegram by lazy {
        com.shlok.ezer.telegram.TelegramRuntime(this,
            com.shlok.ezer.telegram.TelegramStore(java.io.File(filesDir, "telegram"),
                com.shlok.ezer.settings.KeystoreKeyCipher("ezer-telegram-account")))
    }

    
    override val discord by lazy { com.shlok.ezer.discord.DiscordRuntime(this) }

    
    override val slack by lazy { com.shlok.ezer.slack.SlackRuntime(this) }

    
    override val channels by lazy {
        com.shlok.ezer.channel.RemoteChannels(listOf(
            com.shlok.ezer.channel.RemoteChannel(com.shlok.ezer.telegram.TelegramChannel.ID) { telegram },
            com.shlok.ezer.channel.RemoteChannel(com.shlok.ezer.discord.DiscordChannel.ID) { discord },
            com.shlok.ezer.channel.RemoteChannel(com.shlok.ezer.slack.SlackChannel.ID) { slack },
        ))
    }

    
    override val workspaceLookup: com.shlok.ezer.contracts.WorkspaceLookup get() = workspaceResolver

    override val deviceAccessSettings by lazy {
        com.shlok.ezer.settings.DeviceAccessSettings(java.io.File(filesDir, "settings"), com.shlok.ezer.settings.KeystoreKeyCipher("ezer-device-access"))
    }

    override val deviceAccess by lazy { com.shlok.ezer.device.AndroidDeviceAccess(this, deviceAccessSettings) { phone.hub.shell.value } }

    
    override val mcp by lazy {
        val settingsDir = java.io.File(filesDir, "settings")
        val settings = com.shlok.ezer.settings.McpSettings(settingsDir, com.shlok.ezer.settings.KeystoreKeyCipher("ezer-mcp-token"),
            migrateTaskOwner = { remoteTasks.migrateOwner(it, com.shlok.ezer.core.remote.RemoteOwnership.NETWORK) })
        val history = com.shlok.ezer.task.PhoneHistory(conversationAccess, runRecords, detailedTraces.store,
            live = { remoteTasks.list(100) })
        com.shlok.ezer.mcp.McpRuntime(this, settings,
            com.shlok.ezer.settings.McpUsbSettings(settingsDir,
                bootId = { android.provider.Settings.Global.getString(contentResolver, android.provider.Settings.Global.BOOT_COUNT) ?: "null" },
                infoFile = { getExternalFilesDir(null)?.let { java.io.File(it, com.shlok.ezer.core.mcp.McpUsb.INFO_FILE) } },
                migrateTaskOwner = { remoteTasks.migrateOwner(it, com.shlok.ezer.core.remote.RemoteOwnership.USB) }),
            remoteTasks, deviceAccess,
            com.shlok.ezer.settings.RelaySettings(settingsDir, com.shlok.ezer.settings.KeystoreKeyCipher("ezer-remote-relay")),
            history, callPort, remoteCompanion,
            com.shlok.ezer.settings.RelayOAuthStore(settingsDir, com.shlok.ezer.settings.KeystoreKeyCipher("ezer-remote-oauth")))
    }
    override val childRuns by lazy { FileChildRunStore(java.io.File(filesDir, "children-v3.json")) }

    
    override val mcpServers by lazy {
        com.shlok.ezer.settings.McpServerStore(
            java.io.File(filesDir, "settings"),
            com.shlok.ezer.settings.KeystoreKeyCipher("ezer-mcp-servers"),
            stdio = com.shlok.ezer.core.cap.mcp.McpStdioLauncher { workspace, argv, environment ->
                val process = AndroidSandbox(this, SandboxState.get(this)).openProcess(workspace, argv, null, environment)
                object : com.shlok.ezer.core.cap.mcp.McpStdioProcess {
                    override val stdin get() = process.stdin
                    override val stdout get() = process.stdout
                    override val stderr get() = process.stderr
                    override fun close() = process.close()
                }
            },
            catalog = com.shlok.ezer.settings.McpCatalogAssets.load(this),
            packageProvisioner = com.shlok.ezer.mcp.McpPackageManager(AndroidSandbox(this, SandboxState.get(this))),
        )
    }
    
    override val plugins by lazy {
        com.shlok.ezer.plugin.PluginRegistry(filesDir, scope,
            log = { msg, e -> EzerLog.w("EzerPlugin", msg, e) })
    }

    
    override val personas by lazy { com.shlok.ezer.settings.PersonaStore(java.io.File(filesDir, "settings")) }
    override val tabBudget get() = resources.tabBudget

    
    override val pageKeeper: com.shlok.ezer.cap.web.PageKeeper by lazy {
        com.shlok.ezer.cap.web.PageKeeper(this, tabBudget).also { k ->
            k.onClosed = { p, reason ->
                p.runId?.let { runId ->
                    scope.launch(Dispatchers.IO) {
                        runCatching { conversations.updateTurn(p.conversationId, runId) { it.copy(keptPageClosed = reason.wire) } }
                            .onFailure { EzerLog.w("EzerApp", "could not note the kept page closing", it) }
                    }
                }
            }
        }
    }

    
    override val memory: MemoryRuntime by lazy { MemoryRuntime(this) }

    
    override val usage: UsageLedger by lazy { UsageLedger(java.io.File(filesDir, "usage-v1.json")) }

    
    override val providers: ProviderStore by lazy {
        ProviderStore.create(this, usage, "Ezer/${BuildConfig.VERSION_NAME}",
            proactiveUsage = usage::proactiveTokensToday,
            proactiveCalls = usage::proactiveCallsToday,
            externalConfigReferences = {
                conversations.referencedModelConfigIds() +
                    com.shlok.ezer.voice.model.VoiceModelEnvironment.referencedThinkConfigIds(this)
            },
        ).also { store ->
            voiceSettings.reconcileTtsChoice(store)
            scope.launch(Dispatchers.Main.immediate) {
                store.providers.collect { voiceSettings.reconcileTtsChoice(store) }
            }
        }
    }

    
    override val speech: com.shlok.ezer.voice.SpeechSettings by lazy { com.shlok.ezer.voice.SpeechSettings.get(this) }

    
    override val voice: com.shlok.ezer.voice.VoiceInput by lazy { com.shlok.ezer.voice.VoiceInput(this, speech, providers) }

    
    override val chatGptSignIn by lazy {
        com.shlok.ezer.settings.ChatGptSignIns(scope,
            keepAlive = { com.shlok.ezer.settings.ChatGptSignInService.start(this) },
            log = { msg, e -> EzerLog.w("EzerChatGpt", msg, e) })
    }

    
    override val routes: FileRouteStore by lazy { FileRouteStore.create(this) }

    
    override val taskRecovery: TaskRecovery by lazy { TaskRecovery(this, phone.sharedShell) }

    
    override val runStore: RunStore by lazy { FileRunStateStore(java.io.File(filesDir, "runs-v3.json")) }
    override val outbox: Outbox by lazy {
        Outbox(FileOutboxStore(java.io.File(filesDir, "outbox-v3.json"), kept = { RunRecovery.receiptsToKeep(runStore.all()) }))
    }

    
    override val followUpQueue: com.shlok.ezer.task.FollowUpQueue by lazy {
        com.shlok.ezer.task.FollowUpQueue(
            com.shlok.ezer.task.FileFollowUpQueueStore(java.io.File(filesDir, "followups-v1.json")),
        )
    }

    
    override val runRecovery: RunRecovery by lazy {
        val app = this
        val local = LocalChannel { _, delivery ->
            TaskService.ensureChannels(app)
            TaskService.notifyDelivery(app, delivery, TaskService.nextResultId())
        }
        val labels = com.shlok.ezer.ui.ToolLabels()
        RunRecovery(runStore, outbox, { id -> if (id == LocalChannel.ID) local else channels.channelFor(id) }, object : TriggerOutcomes {
            override fun interrupted(key: String, reason: String) = TriggerRuntime.interrupted(app, key, reason)
            override fun delivered(key: String) = TriggerRuntime.delivered(app, key)
            override fun actionFailed(key: String, reason: String) = TriggerRuntime.actionFailed(app, key, reason)
        }, conversations, scope, records = runRecords.reader(), label = labels::label,
            appLabel = { AppLabels.label(app, it) },
            languageTag = { com.shlok.ezer.i18n.AppLanguage.resolved(app).tag },
            clearStaleNotices = { TaskService.clearStaleAttention(app) })
    }

    
    override val webSites: SiteRegistry by lazy { SiteRegistry(java.io.File(filesDir, "web")) }

    
    override val sandboxTree = SandboxTree()

    
    override val tasks = TaskEnvironment()

    
    override val sandboxState: SandboxState by lazy { SandboxState(this) }

    
    override val conversations: ConversationStore by lazy { ConversationStore(this) }
    override val conversationAccess: com.shlok.ezer.contracts.ConversationOps by lazy {
        com.shlok.ezer.chat.ConversationAccessAdapter(conversations, this, userScreens)
    }

    
    override val ownerQuestions: com.shlok.ezer.calls.OwnerQuestions by lazy {
        val io = kotlinx.coroutines.Dispatchers.IO.limitedParallelism(1)
        com.shlok.ezer.calls.OwnerQuestions(
            write = { id, turn -> scope.launch(io) { runCatching { conversations.append(id, turn) } } },
            askedLine = { question, notified ->
                tr(R.string.calls_owner_ask_line, question) + if (notified) "" else "\n" + tr(R.string.calls_owner_ask_notify_off)
            },
            answeredLine = { tr(R.string.calls_owner_ask_answered) },
            withdrawnLine = { tr(R.string.calls_owner_ask_withdrawn) },
        )
    }

    
    override val projects: ProjectStore by lazy { ProjectStore(this) }

    
    override val projectEnv: ProjectEnvStore by lazy {
        ProjectEnvStore(
            java.io.File(filesDir, ProjectEnvStore.DIRECTORY),
            com.shlok.ezer.settings.KeystoreKeyCipher(ProjectEnvStore.KEY_ALIAS),
        )
    }

    
    override fun workspaceEnv(wire: String): Map<String, String> =
        (WorkspaceKey.parse(wire) as? WorkspaceKey.Project)?.let { projectEnv.get(it.id) }.orEmpty()

    override val appAccessControl: com.shlok.ezer.contracts.AppAccessControl = object : com.shlok.ezer.contracts.AppAccessControl {
        override val sensitiveUi: Boolean get() = appAccess.sensitiveUi
        override fun isDenied(packageName: String?): Boolean = appAccess.current().denial(packageName) != null
    }

    override fun activeNotifications(): Array<android.service.notification.StatusBarNotification>? =
        proactive.activeNotifications()

    
    override val workspaceResolver: WorkspaceResolver by lazy { WorkspaceResolver(conversations, projects) }

    
    override val sharedDrafts: SharedDraftStore by lazy { SharedDraftStore(java.io.File(filesDir, "shared-drafts")) }

    
    override val terminals: com.shlok.ezer.terminal.TerminalHub by lazy {
        com.shlok.ezer.terminal.TerminalHub(this, conversations, projects)
    }

    
    val projectDeleter: ProjectDeleter by lazy {
        val app = this
        ProjectDeleter(
            projects, conversations, taskState.activeConversations,
            cancelTasks = { id -> taskState.runs.value.filter { it.conversationId == id }.forEach { TaskService.cancel(app, it.key) } },
            schedulesOf = { id -> TriggerRuntime.list(app).filter { it.threadId == id }.map { it.id } },
            deleteProjectWorkspace = { pid -> SandboxDirs(app).deleteWorkspace(WorkspaceKey.Project(pid)) },
            forgetRemoteTasks = { id ->
                if (com.shlok.ezer.core.remote.RemoteTaskService.isConversation(id)) remoteTasks.forget(id)
            },
            onDeleted = { pid, ids ->
                val imports = com.shlok.ezer.task.DeviceImportStore.get(app)
                imports.removeWorkspace(WorkspaceKey.Project(pid).wire)
                ids.forEach(imports::removeConversation)
                projectEnv.delete(pid)
            },
        )
    }

    private val deskRegistry = lazy { DeskRegistry(this) }

    
    val desks: DeskRegistry by deskRegistry

    
    val deskTurns: com.shlok.ezer.frontdesk.DeskTurns by lazy {
        val app = this
        com.shlok.ezer.frontdesk.DeskTurns(
            conversations,
            { id, words -> desks.executor(id, words) },
            { id, first -> com.shlok.ezer.frontdesk.titleDeskConversation(app, id, first) },
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default),
            kotlinx.coroutines.Dispatchers.IO,
        )
    }

    
    override val deskReportsEnding: (runKey: String, end: TaskState) -> Boolean =
        { runKey, end -> deskRegistry.isInitialized() && desks.reportsEnding(runKey, end) }

    
    val conversationDeleter: ConversationDeleter by lazy {
        val app = this
        ConversationDeleter(
            conversations, taskState.activeConversations,
            forgetRemoteTasks = { id ->
                if (com.shlok.ezer.core.remote.RemoteTaskService.isConversation(id)) remoteTasks.forget(id)
            },
            cancelTasks = { id -> taskState.runs.value.filter { it.conversationId == id }.forEach { TaskService.cancel(app, it.key) } },
            schedulesOf = { id -> TriggerRuntime.list(app).filter { it.threadId == id }.map { it.id } },
            deleteWorkspace = { id ->
                SandboxDirs(app).deleteWorkspace(WorkspaceKey.Conversation(id))
            },
            isSharedWorkspace = { id -> workspaceResolver.isShared(id) },
            onDeleted = { id ->
                com.shlok.ezer.task.DeviceImportStore.get(app).removeConversation(id)
                com.shlok.ezer.chat.KeptFiles.deleteFor(app, id)
            },
        )
    }

    
    override val userScreens: com.shlok.ezer.chat.UserScreenFiles by lazy { com.shlok.ezer.chat.UserScreenFiles(this) }

    
    override val appAccess: com.shlok.ezer.settings.AppAccessStore by lazy {
        com.shlok.ezer.settings.AppAccessStore(java.io.File(filesDir, "app-access.json"))
    }

    private val proactiveLazy = lazy {
        com.shlok.ezer.proactive.ProactiveRuntime.create(this,
            { com.shlok.ezer.proactive.AppGate.of(appAccess.current()) },
            appAccess.state.map { com.shlok.ezer.proactive.AppGate.of(it) }.distinctUntilChanged(),
            com.shlok.ezer.proactive.TriageHooks(
            target = { providers.proactiveTarget() }, model = { call -> providers.proactiveTargeted(call) },
            tokensToday = { usage.proactiveTokensToday() }, callsToday = { usage.proactiveCallsToday() },
            usageVersion = { usage.version }, busy = taskState.busy,
        ),
            keepBound = { com.shlok.ezer.miniapp.NoticeFeedListener.keepBound(this) },
        ) { phone.shellManager.commandRunner }
    }

    
    override val proactive by proactiveLazy

    
    override val proactiveCreated: Boolean get() = proactiveLazy.isInitialized()

    
    override val recommendedTasks: com.shlok.ezer.settings.RecommendedTaskStore by lazy {
        com.shlok.ezer.settings.RecommendedTaskStore(java.io.File(filesDir, com.shlok.ezer.settings.RecommendedTaskStore.FILE))
    }

    
    override val taskState: TaskCenterState by lazy {
        TaskCenterState(getSystemService(android.app.ActivityManager::class.java).isLowRamDevice)
    }

    val taskControl: TaskControl by lazy {
        TaskControlImpl(this, taskState) { followUpQueue.cancel(it) != null }
    }

    
    val foreground = AppForeground()

    
    override val selfUi = com.shlok.ezer.self.SelfUi()

    
    override val updateMirrors: com.shlok.ezer.about.UpdateMirrorStore by lazy {
        com.shlok.ezer.about.UpdateMirrorStore(java.io.File(filesDir, com.shlok.ezer.about.UpdateMirrorStore.FILE))
    }

    
    override val updates: com.shlok.ezer.about.UpdateChecker by lazy {
        com.shlok.ezer.about.UpdateChecker(java.io.File(filesDir, "update-v1.json"), BuildConfig.VERSION_NAME,
            mirrorSettings = updateMirrors::snapshot,
            deviceAbis = com.shlok.ezer.device.DeviceProfiles.identity.abis)
    }

    override val apkUpdater by lazy {
        com.shlok.ezer.about.ApkUpdater(this, mirrorSettings = updateMirrors::snapshot)
    }
    override val automaticUpdates by lazy { com.shlok.ezer.about.AutomaticUpdates(this, apkUpdater) }

    
    val capsule: CapsuleController by lazy { CapsuleController(this, taskState, foreground, resources.takeoverQueue) }
    override val capsuleShowing get() = capsule.showing

    override fun selfPort(conversationId: String, runKey: String): com.shlok.ezer.core.self.SelfPort =
        com.shlok.ezer.self.AndroidSelfPort(this, conversationId, runKey)

    
    override val voicePlayer by lazy { com.shlok.ezer.voice.VoicePlayer(this) }
    override val voiceSettings by lazy {
        com.shlok.ezer.settings.VoiceSettings(getSharedPreferences(FeatureFlags.PREFS, MODE_PRIVATE))
    }

    
    val chatMedia by lazy {
        com.shlok.ezer.media.ChatMedia(this, workspaceResolver, voicePlayer::play) { com.shlok.ezer.voice.speakReadAloud(this, it) }
    }

    
    override lateinit var teach: TeachRuntime
        private set
    override val teachReady: Boolean get() = ::teach.isInitialized

    
    override val chat: ChatViewModel by lazy { chatViewModel(this) }

    
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            OnDeviceEngines.shared.release()
            com.shlok.ezer.cap.phone.a11y.PhoneOcr.arabicScript?.release()
        }
    }

    override fun onCreate() {
        super.onCreate()
        com.shlok.ezer.ui.theme.animatorScaleProvider = com.shlok.ezer.task.TaskRecovery::userAnimatorScale
        com.shlok.ezer.ui.theme.appearanceProvider = { com.shlok.ezer.settings.rememberAppearance() }
        com.shlok.ezer.cap.sandbox.sandboxProxyProvider = { com.shlok.ezer.settings.NetProxyStore.get(it).get() }
        com.shlok.ezer.cap.phone.setup.recoveryAccessFactory = {
            com.shlok.ezer.settings.RecoverySettings(com.shlok.ezer.settings.RecoverySettings.prefs(it))
        }
        com.shlok.ezer.cap.phone.shell.helperDownloadPolicyFactory = { ctx ->
            com.shlok.ezer.cap.phone.shell.HelperDownloadPolicyAccess {
                val p = com.shlok.ezer.settings.DeviceDirectoryStore.get(ctx).download()
                com.shlok.ezer.cap.phone.shell.HelperDownloadPolicy(p.enabled, p.revision)
            }
        }
        com.shlok.ezer.cap.sandbox.grantedFolderStoreFactory = { com.shlok.ezer.settings.DeviceDirectoryStore.get(it) }
        val t = com.shlok.ezer.diag.StartupTimer()
        t.step("log init") { EzerLog.init(filesDir) }
        t.step("crash guard") { com.shlok.ezer.diag.CrashGuard.install(this) }
        if (BuildConfig.DEBUG && android.app.Application.getProcessName() == packageName) {
            android.os.StrictMode.setThreadPolicy(
                android.os.StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads()
                    .detectDiskWrites()
                    .detectNetwork()
                    .penaltyLog()
                    .build(),
            )
        }
        com.shlok.ezer.core.screen.vision.ModelImage.installed = com.shlok.ezer.media.BitmapImageOps
        com.shlok.ezer.cap.phone.a11y.PhoneOcr.arabicScript = com.shlok.ezer.cap.phone.a11y.ArabicScriptOcr(this)
        scope.launch(Dispatchers.IO) {
            while (true) {
                kotlinx.coroutines.delay(LOG_FLUSH_MS)
                EzerLog.flush()
            }
        }
        // One-time legacy voice migration before any migrated consumer is initialized; a failure retains legacy behavior.
        t.step("legacy voice migration") { runCatching { migrateLegacyVoice() } }
        t.step("plain data migration") { runCatching { com.shlok.ezer.backup.PlainData.migrate(this) } }
        runStartupChores(scope, startupChores())
        t.step("app language") { AppLanguage.applyDefaultLocale(this) }
        UiText.source = ResourceTexts { AppLanguage.resources(this) }
        com.shlok.ezer.core.agent.FailureTexts.localized = { com.shlok.ezer.task.failureText(it) }
        com.shlok.ezer.cap.phone.a11y.ScreenAccessibility.splashSkipProvider = { FeatureFlags.get(it).splashSkip() }
        com.shlok.ezer.cap.phone.a11y.overlayThemeWrapper = { content ->
            com.shlok.ezer.ui.theme.EzerTheme(
                appearance = com.shlok.ezer.settings.rememberAppearance(),
                reduceMotion = com.shlok.ezer.ui.theme.animationsOff(this@EzerApp),
                content = content,
            )
        }
        com.shlok.ezer.takeover.TakeoverHost.current = com.shlok.ezer.task.TaskTakeoverHost
        com.shlok.ezer.i18n.ClockFormat.uses24Hour = { android.text.format.DateFormat.is24HourFormat(this) }
        t.step("teach recover") {
            teach = TeachRuntime(this, taskState)
            teach.recover()
        }
        registerActivityLifecycleCallbacks(foreground)
        val flags = t.step("feature flags") { FeatureFlags.get(this) }
        t.step("net proxy") {
            com.shlok.ezer.settings.NetProxyStore.get(this)
            com.shlok.ezer.core.net.NetProxy.shared.installSocksAuth()
        }
        scope.launch(Dispatchers.IO) { runCatching { com.shlok.ezer.cap.web.WebProxy.apply(this@EzerApp) } }
        scope.launch(Dispatchers.IO) { com.shlok.ezer.device.DeviceProfiles.current }
        t.step("capsule") { capsule.start() }
        t.step("shell manager") { phone.shellManager.start() }
        t.step("phone recovery") { phone.recovery.start() }
        scope.launch(Dispatchers.IO) {
            com.shlok.ezer.cap.phonedata.PhoneDataAutoGrant.watch(phone.shellControl.status) { phoneData.grantAll() }
        }
        t.step("restore wish") {
            com.shlok.ezer.cap.phone.setup.RestoreWishSync(
                phone.hub, com.shlok.ezer.capsule.CapsulePrefs.get(this).capsuleModeChanges().map { it == com.shlok.ezer.capsule.CapsuleMode.Always }, taskState.busy, phone.recoverySettings.consent,
                phone.recovery.accessibility,
            ).start()
        }
        scope.launch { taskRecovery.recover() }
        t.step("run recovery") { runRecovery.recover() }.let { if (it.isNotEmpty()) EzerLog.w("EzerTask", "${it.size} runs interrupted by process restart") }
        if (com.shlok.ezer.diag.CrashGuard.crashLoop) skippedAutoStart = true
        else {
            t.step("channels") { channels.ensureRunning() }
            if (flags.proactive()) t.step("proactive") { proactive.start() }
        }
        scope.launch(Dispatchers.IO) { com.shlok.ezer.miniapp.NoticeFeedListener.sync(this@EzerApp) }
        scope.launch(Dispatchers.IO) { runCatching { TriggerRuntime.syncTimeZone(this@EzerApp); TriggerRuntime.rearm(this@EzerApp) } }
        scope.launch(Dispatchers.IO) { runCatching { mcp.writeUsbScript() }.onFailure { EzerLog.w("EzerMcp", "cannot write USB script", it) } }
        t.step("runtime preparer") { RuntimePreparer.ensure(this) }
        SkillsSync.imported = { memory.skills().importedFiles() }
        scope.launch {
            SandboxState.get(this@EzerApp).status.first { it is SandboxStatus.Ready }
            val state = SandboxState.get(this@EzerApp)
            runCatching { SkillsSync.sync(SandboxDirs(this@EzerApp)) { state.status.value is SandboxStatus.Ready } }
        }
        val sinceProcessStart = android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()
        com.shlok.ezer.diag.StartupReport.last = t.finish(sinceProcessStart).also { android.util.Log.i("EzerStartup", it.summary()) }
    }

    /** One-time legacy voice migration; builds the read-only snapshot without initializing [calls]. */
    private fun migrateLegacyVoice() {
        val environment = com.shlok.ezer.voice.model.VoiceModelEnvironment.get(this)
        val source = com.shlok.ezer.voice.model.LegacyVoiceSnapshotSource {
            val profileStore = com.shlok.ezer.calls.CallVoiceProfileStore.create(this)
            val activeProfileId = com.shlok.ezer.calls.CallSettings.create(this).state.value.activeVoiceProfileId
            com.shlok.ezer.voice.model.LegacyVoiceSnapshot(
                speech = speech.legacySnapshot(),
                tts = voiceSettings.legacySnapshot(),
                realtime = profileStore.legacySnapshot(activeProfileId),
            )
        }
        environment.migrateLegacy(source)
    }

    
    @Volatile private var skippedAutoStart = false

    
    override fun stopCapsuleNow() {
        capsule.stopNow()
    }

    override fun yieldCapsuleToTeaching() {
        capsule.yieldToTeaching()
    }

    override fun handInToCapsule(shot: com.shlok.ezer.core.screen.user.CapturedScreen?, words: String, onSentLabel: (String) -> Unit): Boolean =
        capsule.handIn(shot, words) { kind -> onSentLabel(kind.name) }

    override fun externalDesk(uploads: com.shlok.ezer.core.remote.RemoteUploads?): com.shlok.ezer.frontdesk.ExternalDeskEntry =
        com.shlok.ezer.frontdesk.ExternalDeskEntry(
            this, conversations, desks, deskTurns,
            buildTextDeskBrain = { id, choice, via -> com.shlok.ezer.frontdesk.textDeskBrain(this, id, choice, via) },
            uploads = uploads,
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
}

private const val LOG_FLUSH_MS = 5 * 60_000L
