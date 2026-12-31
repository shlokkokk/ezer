package com.shlok.ezer

import com.shlok.ezer.cap.sandbox.AndroidSandbox
import com.shlok.ezer.cap.sandbox.SandboxDirs
import com.shlok.ezer.cap.sandbox.SandboxState
import com.shlok.ezer.contracts.WorkspaceKey
import com.shlok.ezer.chat.ConversationDeleter
import com.shlok.ezer.chat.ProjectDeleter
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.platform.AppLabels
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.proactiveTarget
import com.shlok.ezer.settings.proactiveTargeted
import com.shlok.ezer.task.LocalChannel
import com.shlok.ezer.task.RunRecovery
import com.shlok.ezer.task.TaskService
import com.shlok.ezer.task.TriggerOutcomes
import com.shlok.ezer.task.TriggerRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.app

internal fun runRecovery(app: EzerApp): RunRecovery {
    val local = LocalChannel { _, delivery ->
        TaskService.ensureChannels(app)
        TaskService.notifyDelivery(app, delivery, TaskService.nextResultId())
    }
    val labels = com.shlok.ezer.i18n.ToolLabels()
    return RunRecovery(app.runStore, app.outbox, { id -> if (id == LocalChannel.ID) local else app.channels.channelFor(id) }, object : TriggerOutcomes {
        override fun interrupted(key: String, reason: String) = TriggerRuntime.interrupted(app, key, reason)
        override fun delivered(key: String) = TriggerRuntime.delivered(app, key)
        override fun actionFailed(key: String, reason: String) = TriggerRuntime.actionFailed(app, key, reason)
    }, app.conversations, app.appScope, records = app.runRecords.reader(), label = labels::label,
        appLabel = { AppLabels.label(app, it) },
        languageTag = { com.shlok.ezer.i18n.AppLanguage.resolvedTag(app) },
        clearStaleNotices = {
            TaskService.clearStaleAttention(app)
            com.shlok.ezer.calls.OwnerAskNotifier.clearStale(app)
        })
}

internal fun projectDeleter(app: EzerApp): ProjectDeleter {
    return ProjectDeleter(
        app.projects, app.conversations, app.taskState.activeConversations,
        cancelTasks = { id -> app.followUpQueue.dropConversation(id); app.taskState.runs.value.filter { it.conversationId == id }.forEach { TaskService.cancel(app, it.key) } },
        schedulesOf = { id -> TriggerRuntime.list(app).filter { it.threadId == id }.map { it.id } },
        deleteProjectWorkspace = { pid -> SandboxDirs(app).deleteWorkspace(WorkspaceKey.Project(pid)) },
        forgetRemoteTasks = { id ->
            if (com.shlok.ezer.core.engine.remote.RemoteTaskService.isConversation(id)) app.remoteTasks.forget(id)
        },
        onDeleted = { pid, ids ->
            val imports = com.shlok.ezer.task.DeviceImportStore.get(app)
            imports.removeWorkspace(WorkspaceKey.Project(pid).wire)
            ids.forEach(imports::removeConversation)
            app.projectEnv.delete(pid)
        },
        deleteChat = { id -> app.conversationDeleter.delete(id) },
    )
}

internal fun conversationDeleter(app: EzerApp): ConversationDeleter {
    return ConversationDeleter(
        app.conversations, app.taskState.activeConversations,
        forgetRemoteTasks = { id ->
            if (com.shlok.ezer.core.engine.remote.RemoteTaskService.isConversation(id)) app.remoteTasks.forget(id)
        },
        cancelTasks = { id -> app.followUpQueue.dropConversation(id); app.taskState.runs.value.filter { it.conversationId == id }.forEach { TaskService.cancel(app, it.key) } },
        schedulesOf = { id -> TriggerRuntime.list(app).filter { it.threadId == id }.map { it.id } },
        deleteWorkspace = { id ->
            SandboxDirs(app).deleteWorkspace(WorkspaceKey.Conversation(id))
        },
        isSharedWorkspace = { id -> app.workspaceResolver.isShared(id) },
        deleteRuns = { ids ->
            app.runRecords.delete(ids)
            ids.forEach(app.detailedTraces.store::delete)
        },
        onDeleted = { id ->
            app.followUpQueue.dropConversation(id)
            com.shlok.ezer.task.DeviceImportStore.get(app).removeConversation(id)
            com.shlok.ezer.chat.KeptFiles.deleteFor(app, id)
        },
    )
}

internal fun mcpRuntime(app: EzerApp): com.shlok.ezer.mcp.McpRuntime {
    val settingsDir = java.io.File(app.filesDir, "settings")
    val settings = com.shlok.ezer.settings.McpSettings(settingsDir, com.shlok.ezer.settings.KeystoreKeyCipher("ezer-mcp-token"),
        migrateTaskOwner = { app.remoteTasks.migrateOwner(it, com.shlok.ezer.core.engine.remote.RemoteOwnership.NETWORK) })
    val history = com.shlok.ezer.task.PhoneHistory(app.conversationAccess, app.runRecords, app.detailedTraces.store,
        live = { app.remoteTasks.list(100) })
    return com.shlok.ezer.mcp.McpRuntime(app, settings,
        com.shlok.ezer.settings.McpUsbSettings(settingsDir,
            bootId = { android.provider.Settings.Global.getString(app.contentResolver, android.provider.Settings.Global.BOOT_COUNT) ?: "null" },
            infoFile = { app.getExternalFilesDir(null)?.let { java.io.File(it, com.shlok.ezer.core.engine.mcp.UsbConnection.INFO_FILE) } },
            migrateTaskOwner = { app.remoteTasks.migrateOwner(it, com.shlok.ezer.core.engine.remote.RemoteOwnership.USB) }),
        app.remoteTasks, app.deviceAccess,
        com.shlok.ezer.settings.RelaySettings(settingsDir, com.shlok.ezer.settings.KeystoreKeyCipher("ezer-remote-relay")),
        history, app.callPort, app.remoteCompanion,
        com.shlok.ezer.settings.RelayOAuthStore(settingsDir, com.shlok.ezer.settings.KeystoreKeyCipher("ezer-remote-oauth")))
}

/** The one place that turns the generated build values into the value library modules read. */
internal fun appInfoOfThisBuild() = com.shlok.ezer.platform.AppInfo(
    versionName = BuildConfig.VERSION_NAME, versionCode = BuildConfig.VERSION_CODE, gitHash = BuildConfig.GIT_HASH,
    beta = BuildConfig.BETA, debug = BuildConfig.DEBUG,
    detailedTraces = BuildConfig.DEBUG || BuildConfig.BUILD_TYPE == "perf", adbLogs = BuildConfig.ADB_LOGS,
)

internal fun mcpServerStore(app: EzerApp): com.shlok.ezer.settings.McpServerStore {
    return com.shlok.ezer.settings.McpServerStore(
        java.io.File(app.filesDir, "settings"),
        com.shlok.ezer.settings.KeystoreKeyCipher("ezer-mcp-servers"),
        clientVersion = app.appInfo.versionName,
        stdio = com.shlok.ezer.core.engine.mcpclient.McpStdioLauncher { workspace, argv, environment ->
            val process = AndroidSandbox(app, SandboxState.get(app)).openProcess(workspace, argv, null, environment, maxSeconds = 0)
            object : com.shlok.ezer.core.engine.mcpclient.McpStdioProcess {
                override val stdin get() = process.stdin
                override val stdout get() = process.stdout
                override val stderr get() = process.stderr
                override fun close() = process.close()
            }
        },
        catalog = com.shlok.ezer.settings.McpCatalogAssets.load(app),
        packageProvisioner = com.shlok.ezer.mcp.McpPackageManager(AndroidSandbox(app, SandboxState.get(app))),
    )
}

internal fun ownerQuestions(app: EzerApp): com.shlok.ezer.calls.OwnerQuestions {
    val io = kotlinx.coroutines.Dispatchers.IO.limitedParallelism(1)
    return com.shlok.ezer.calls.OwnerQuestions(
        write = { id, turn -> app.appScope.launch(io) { runCatching { app.conversations.append(id, turn) } } },
        askedLine = { question, notified ->
            S.app.callsOwnerAskLine(question = question) + if (notified) "" else "\n" + S.app.callsOwnerAskNotifyOff
        },
        answeredLine = { S.app.callsOwnerAskAnswered },
        withdrawnLine = { S.app.callsOwnerAskWithdrawn },
    )
}

internal fun deskTurns(app: EzerApp): com.shlok.ezer.chat.DeskTurns {
    return com.shlok.ezer.chat.DeskTurns(
        app.conversations,
        { id, words -> app.desks.executor(id, words) },
        { id, first -> com.shlok.ezer.frontdesk.titleDeskConversation(app, id, first) },
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default),
        kotlinx.coroutines.Dispatchers.IO,
    )
}

internal fun proactiveRuntime(app: EzerApp): com.shlok.ezer.proactive.ProactiveRuntime {
    return com.shlok.ezer.proactive.ProactiveRuntime.create(app,
        { com.shlok.ezer.proactive.AppGate.of(app.appAccess.current()) },
        app.appAccess.state.map { com.shlok.ezer.proactive.AppGate.of(it) }.distinctUntilChanged(),
        com.shlok.ezer.proactive.TriageHooks(
        target = { app.providers.proactiveTarget() }, model = { call -> app.providers.proactiveTargeted(call) },
        tokensToday = { app.usage.proactiveTokensToday() }, callsToday = { app.usage.proactiveCallsToday() },
        usageVersion = { app.usage.version }, busy = app.taskState.busy,
    ),
        keepBound = { com.shlok.ezer.miniapp.NoticeFeedListener.keepBound(app) },
    ) { app.phone.shellManager.commandRunner }
}

/** Notes in the chat when a page that was kept open for the user is closed. */
internal fun pageKeeper(app: EzerApp): com.shlok.ezer.cap.web.PageKeeper =
    com.shlok.ezer.cap.web.PageKeeper(app, app.tabBudget).also { k ->
        k.onClosed = { p, reason ->
            p.runId?.let { runId ->
                app.appScope.launch(Dispatchers.IO) {
                    runCatching { app.conversations.updateTurn(p.conversationId, runId) { it.copy(keptPageClosed = reason.wire) } }
                        .onFailure { EzerLog.w("EzerApp", "could not note the kept page closing", it) }
                }
            }
        }
    }

internal fun providerStore(app: EzerApp): ProviderStore =
    ProviderStore.create(app, app.usage, "Ezer/${BuildConfig.VERSION_NAME}",
        proactiveUsage = app.usage::proactiveTokensToday,
        proactiveCalls = app.usage::proactiveCallsToday,
        externalConfigReferences = {
            app.conversations.referencedModelConfigIds() +
                com.shlok.ezer.voice.model.VoiceModelEnvironment.referencedThinkConfigIds(app)
        },
    ).also { store ->
        app.voiceSettings.reconcileTtsChoice(store)
        app.appScope.launch(Dispatchers.Main.immediate) {
            store.providers.collect { app.voiceSettings.reconcileTtsChoice(store) }
        }
    }

internal fun chatMedia(app: EzerApp): com.shlok.ezer.media.ChatMedia =
    com.shlok.ezer.media.ChatMedia(app, app.workspaceResolver, app.voicePlayer::play) {
        com.shlok.ezer.voice.speakReadAloud(app, app.voiceSettings, app.voicePlayer, it)
    }

/** One-time legacy voice migration; builds the read-only snapshot without initializing [EzerApp.calls]. */
internal fun migrateLegacyVoice(app: EzerApp) {
    val environment = com.shlok.ezer.voice.model.VoiceModelEnvironment.get(app)
    val source = com.shlok.ezer.voice.model.LegacyVoiceSnapshotSource {
        val profileStore = com.shlok.ezer.calls.CallVoiceProfileStore.create(app)
        val activeProfileId = com.shlok.ezer.calls.CallSettings.create(app).state.value.activeVoiceProfileId
        com.shlok.ezer.voice.model.LegacyVoiceSnapshot(
            speech = app.speech.legacySnapshot(),
            tts = app.voiceSettings.legacySnapshot(),
            realtime = profileStore.legacySnapshot(activeProfileId),
        )
    }
    environment.migrateLegacy(source)
}
