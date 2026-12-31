package com.shlok.ezer

import com.shlok.ezer.calls.setupStepsLeft
import com.shlok.ezer.channel.ownerTargets
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.InstallResult
import com.shlok.ezer.core.miniapp.PackageContent
import com.shlok.ezer.voice.model.settingsProtocol

internal class AppChannelTaskAccess(private val app: EzerApp) : com.shlok.ezer.contracts.ChannelTaskAccess {
    private val channels get() = com.shlok.ezer.channel.RemoteChannels.of(app)

    override fun firstOwnerTarget() =
        channels.ownerTargets(
            com.shlok.ezer.channel.ChannelActivity.lastActive(app),
        ).firstOrNull()

    override fun unlockCheck(channelId: String) = channels.unlockCheck(channelId)

    override fun isOwnerSender(peer: com.shlok.ezer.core.run.ChannelPeer) =
        channels.runtimeFor(peer.channelId)?.isOwnerSender(peer) == true

    override fun allowsPhoneTasks(peer: com.shlok.ezer.core.run.ChannelPeer) =
        channels.runtimeFor(peer.channelId)?.allowsPhoneTasks(peer) == true

    override fun channelFor(channelId: String) = channels.channelFor(channelId)

    override fun ownerPort(runKey: String) =
        com.shlok.ezer.channel.AndroidChannelOwnerPort(app, runKey).takeIf { it.channels().isNotEmpty() }

    override fun pushToOwnerChannel(
        context: android.content.Context,
        key: String,
        text: String,
        peer: com.shlok.ezer.core.run.ChannelPeer?,
    ) {
        com.shlok.ezer.channel.pushToOwnerChannel(context, key, text, peer)
    }
}

internal class AppPluginTaskAccess(private val app: EzerApp) : com.shlok.ezer.contracts.PluginTaskAccess {
    private val plugins get() = com.shlok.ezer.plugin.PluginRegistry.of(app)
    private val env get() = com.shlok.ezer.settings.EnvVarStore.get(app)

    override fun skillsSnapshot() = plugins.skillsSnapshot()

    override fun toolSpecs() = plugins.toolSpecs()

    override fun scriptRunner() = com.shlok.ezer.plugin.PluginScriptRunner(envProvider = { env.all() })

    override fun promptTransform(modelName: () -> String): suspend (String) -> String {
        val hook = com.shlok.ezer.plugin.PluginPromptHook(plugins, scriptRunner(), modelName, { env.all() })
        return { hook.transform(it) }
    }
}

internal class AppLaunchPortImpl(private val app: EzerApp) : com.shlok.ezer.contracts.AppLaunchPort {
    override val isForeground: Boolean get() = com.shlok.ezer.ui.MainActivity.foreground
    override fun openConversationIntent(threadId: String?): android.content.Intent =
        android.content.Intent(app, com.shlok.ezer.ui.MainActivity::class.java)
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

internal class AppMcpResultStoreFactory(private val app: EzerApp) : com.shlok.ezer.contracts.McpResultStoreFactory {
    override fun open(workspaceKeyWire: String): com.shlok.ezer.core.engine.mcpclient.McpResultStore =
        com.shlok.ezer.mcp.ConversationMcpResultStore(
            com.shlok.ezer.cap.sandbox.SandboxDirs(app),
            com.shlok.ezer.contracts.WorkspaceKey.parse(workspaceKeyWire),
        )
}

internal class AppSystemPermissionAccess(private val app: EzerApp) : com.shlok.ezer.contracts.SystemPermissionAccess {
    override fun callsEnabled(): Boolean = com.shlok.ezer.calls.CallRuntime.of(app).settings.state.value.enabled
    override fun callStepsLeft(): Int = com.shlok.ezer.calls.CallRuntime.of(app).setupStepsLeft()
    override fun proactiveEnabled(): Boolean = com.shlok.ezer.proactive.ProactiveRuntime.of(app).enabled.value
    override fun proactiveAuthorized(): Boolean = com.shlok.ezer.proactive.ProactiveRuntime.of(app).authorized()
    override fun canScheduleExactAlarms(): Boolean = com.shlok.ezer.task.TriggerRuntime.canScheduleExactly(app)
}

internal class AppTaskMemoryAccess(private val app: EzerApp) : com.shlok.ezer.contracts.TaskMemoryAccess {
    private val runtime get() = com.shlok.ezer.memory.MemoryRuntime.of(app)
    override val scope get() = runtime.scope
    override val skillFetch get() = com.shlok.ezer.memory.SkillSources.fetch
    override fun store() = runtime.store()
    override fun skills() = runtime.skills()
    override fun profile() = runtime.profile()
    override fun appKnowledge() = runtime.appKnowledge()
    override fun screenMaps() = runtime.screenMaps()
    override fun taskMemory() = runtime.taskMemory()
    override fun publish(notes: com.shlok.ezer.contracts.TaskRunNotes) = runtime.publish(notes)
}

internal class AppTaskVoiceAccess : com.shlok.ezer.contracts.TaskVoiceAccess {
    override fun isSttMigrated(context: android.content.Context): Boolean =
        com.shlok.ezer.voice.model.VoiceModelEnvironment.get(context).stt.migrated

    override fun hasBatchSttModel(context: android.content.Context): Boolean =
        try {
            com.shlok.ezer.voice.model.VoiceModelEnvironment.get(context).stt.batchModel() != null
        } catch (_: com.shlok.ezer.voice.model.VoiceModelError) {
            false
        }

    override fun legacyTranscribePort(
        context: android.content.Context,
        conversationId: String,
        readAudio: suspend (String) -> ByteArray,
    ): com.shlok.ezer.core.media.TranscribePort? {
        val voiceModels = com.shlok.ezer.voice.model.VoiceModelEnvironment.get(context)
        val choice = com.shlok.ezer.voice.SpeechSettings.of(context).choice.value as? com.shlok.ezer.voice.SpeechChoice.Provider
            ?: return null
        com.shlok.ezer.settings.ProviderStore.get(context).provider(choice.providerId) ?: return null
        return com.shlok.ezer.voice.AndroidTranscribePort(context, conversationId, choice, voiceModels.stt, readFile = readAudio)
    }

    override fun migratedTranscribePort(
        context: android.content.Context,
        conversationId: String,
        readAudio: suspend (String) -> ByteArray,
        switches: com.shlok.ezer.core.engine.model.ModelSwitches?,
    ): com.shlok.ezer.core.media.TranscribePort {
        val voiceModels = com.shlok.ezer.voice.model.VoiceModelEnvironment.get(context)
        return com.shlok.ezer.voice.AndroidTranscribePort(context, conversationId, null, voiceModels.stt, switches, readAudio)
    }

    override fun isTtsMigrated(context: android.content.Context): Boolean =
        com.shlok.ezer.voice.model.VoiceModelEnvironment.get(context).tts.migrated

    override fun migratedTtsModel(
        context: android.content.Context,
        capabilitiesForProtocolName: (String) -> com.shlok.ezer.core.model.TtsCapabilities,
    ): Pair<com.shlok.ezer.core.model.TtsModel, com.shlok.ezer.core.model.TtsCapabilities>? {
        val voiceModels = com.shlok.ezer.voice.model.VoiceModelEnvironment.get(context)
        val ref = voiceModels.tts.current() ?: return null
        return try {
            val protocol = voiceModels.tts.requireModel(ref).model.tts?.protocol
                ?.settingsProtocol()?.name ?: return null
            val caps = capabilitiesForProtocolName(protocol)
            val model = voiceModels.tts.createSpeaker(context, ref, caps)
            model to caps
        } catch (_: com.shlok.ezer.voice.model.VoiceModelError) {
            null
        }
    }

    override suspend fun playTtsResponse(context: android.content.Context, bytes: ByteArray, mime: String) {
        com.shlok.ezer.voice.VoicePlayer.of(context).play(bytes, mime)
    }
}

internal class AppMiniAppsAccess(private val app: EzerApp) : com.shlok.ezer.contracts.MiniAppsAccess {
    override fun indexWanted(origin: com.shlok.ezer.core.run.RunOrigin, scope: String?, conditionCheck: Boolean): Boolean =
        com.shlok.ezer.miniapp.MiniApps.indexWanted(origin, scope, conditionCheck)

    override fun index(task: String, conversationId: String, scope: String?): String? =
        com.shlok.ezer.miniapp.MiniApps.get(app).index(task, conversationId, scope)

    override val port: com.shlok.ezer.core.miniapp.MiniAppPort get() = com.shlok.ezer.miniapp.MiniApps.get(app).port

    override suspend fun install(content: PackageContent, origin: AppOrigin): InstallResult =
        com.shlok.ezer.miniapp.MiniAppTransfer.install(app, content, origin)

    override fun beforeBackup() = com.shlok.ezer.miniapp.MiniApps.get(app).checkpointAll()

    override fun beforeRestore() = com.shlok.ezer.miniapp.MiniApps.get(app).releaseForRestore()

    override fun afterRestore() = com.shlok.ezer.miniapp.MiniApps.get(app).restored()

    override fun deskIndex(said: String): String? = com.shlok.ezer.miniapp.MiniApps.get(app).deskIndex(said)

    override fun toolsWanted(conditionCheck: Boolean): Boolean =
        com.shlok.ezer.miniapp.MiniApps.toolsWanted(conditionCheck)

    override fun taskPort(onMark: (com.shlok.ezer.core.miniapp.MiniAppMark) -> Unit): com.shlok.ezer.core.miniapp.MiniAppPort =
        com.shlok.ezer.miniapp.MiniApps.get(app).taskPort(onMark)

    override fun feedRunTitle(appId: String, goal: String): String? =
        com.shlok.ezer.miniapp.MiniApps.get(app).feedRunTitle(appId, goal)

    override fun namesById(): Map<String, String> = namesOrNull().orEmpty()

    override fun namesOrNull(): Map<String, String>? =
        runCatching { com.shlok.ezer.miniapp.MiniApps.get(app).store.list().associate { it.id to it.name } }.getOrNull()

    override val changes: kotlinx.coroutines.flow.Flow<Any> get() = com.shlok.ezer.miniapp.MiniApps.get(app).changes

    override fun open(context: android.content.Context, appId: String) =
        com.shlok.ezer.miniapp.MiniAppActivity.open(context, appId)

    override fun openImport(context: android.content.Context, bytes: ByteArray) =
        com.shlok.ezer.miniapp.MiniAppImportActivity.openHanded(context, com.shlok.ezer.miniapp.MiniAppTransfer.handoff(bytes, AppOrigin.Imported))

    override fun manifestOf(appId: String): com.shlok.ezer.core.miniapp.MiniAppManifest? =
        runCatching { com.shlok.ezer.miniapp.MiniApps.get(app).store.manifest(appId) }.getOrNull()
}

internal class AppNoticeFeedAccess : com.shlok.ezer.contracts.NoticeFeedAccess {
    override fun keepBound(context: android.content.Context): Boolean =
        com.shlok.ezer.miniapp.NoticeFeedListener.keepBound(context)

    override fun post(context: android.content.Context, sbn: android.service.notification.StatusBarNotification) {
        com.shlok.ezer.miniapp.NoticeFeedDispatcher.post(context, sbn)
    }
}

internal class AppNoticeHintAccess(private val app: EzerApp) : com.shlok.ezer.contracts.NoticeHintAccess {
    override fun unseenCount() = com.shlok.ezer.proactive.NoticeHintList.unseenCount(app)

    override suspend fun openTalk() = com.shlok.ezer.proactive.NoticeHintList.openTalk(app)
}

internal class AppNoticeListenerAccess : com.shlok.ezer.contracts.NoticeListenerAccess {
    override fun unbindIfConnected() = com.shlok.ezer.proactive.NoticeListenerService.current?.unbindQuietly() == true
}

internal fun appCapsulePins(app: EzerApp): com.shlok.ezer.contracts.CapsulePins =
    com.shlok.ezer.capsule.CapsuleMiniAppPins(app) { app.speech.choice.value != com.shlok.ezer.voice.SpeechChoice.Off }

/** Pages of the user's browser that a task borrows. */
internal class AppBrowserLoans : com.shlok.ezer.contracts.BrowserLoanAccess {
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

internal class AppDeskModelAccess : com.shlok.ezer.contracts.DeskModelAccess {
    override fun model(context: android.content.Context, effortCap: ((String?) -> String?)?) =
        com.shlok.ezer.frontdesk.deskModel(context, effortCap = effortCap)

    override val phoneEffortCap: (String?) -> String? = com.shlok.ezer.frontdesk.phoneEffortCap
}

/** The rules for apps Ezer may use, as the lower modules see them. */
internal class AppAccessGate(private val access: dagger.Lazy<com.shlok.ezer.settings.AppAccessStore>) : com.shlok.ezer.contracts.AppAccessControl {
    override val sensitiveUi: Boolean get() = access.get().sensitiveUi
    override fun isDenied(packageName: String?): Boolean = access.get().current().denial(packageName) != null
}
