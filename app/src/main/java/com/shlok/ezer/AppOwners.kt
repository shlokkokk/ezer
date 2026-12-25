package com.shlok.ezer

/**
 * Who can ask the application for what. Lower modules know only their own small interface. Every value is read when it is needed
 * and made on first use, so holding the application makes nothing.
 */
interface AppOwners :
    EzerRootHost,
    com.shlok.ezer.about.ApkUpdater.Owner,
    com.shlok.ezer.about.AutomaticUpdates.Owner,
    com.shlok.ezer.about.UpdateChecker.Owner,
    com.shlok.ezer.calls.CallRuntime.Owner,
    com.shlok.ezer.calls.OwnerQuestions.Owner,
    com.shlok.ezer.cap.phone.PhoneServices.Owner,
    com.shlok.ezer.cap.phonedata.AndroidPhoneData.Owner,
    com.shlok.ezer.cap.appactions.AndroidAppActions.Owner,
    com.shlok.ezer.cap.sandbox.SandboxOwner,
    com.shlok.ezer.cap.web.WebOwner,
    com.shlok.ezer.channel.RemoteChannels.Owner,
    com.shlok.ezer.chat.ConversationStore.Owner,
    com.shlok.ezer.chat.ProjectEnvStore.Owner,
    com.shlok.ezer.chat.ProjectStore.Owner,
    com.shlok.ezer.chat.SharedDraftStore.Owner,
    com.shlok.ezer.chat.UserScreenFiles.Owner,
    com.shlok.ezer.chat.WorkspaceResolver.Owner,
    com.shlok.ezer.chat.ui.ChatViewModel.Owner,
    com.shlok.ezer.contracts.ActiveNotificationsOwner,
    com.shlok.ezer.contracts.AppAccessControl.Owner,
    com.shlok.ezer.contracts.AppLaunchPort.Owner,
    com.shlok.ezer.contracts.AppScopeOwner,
    com.shlok.ezer.contracts.AppStartupOwner,
    com.shlok.ezer.contracts.BrowserLoanAccess.Owner,
    com.shlok.ezer.contracts.CapsuleControlOwner,
    com.shlok.ezer.contracts.CapsuleModeAccess.Owner,
    com.shlok.ezer.contracts.CapsulePins.Owner,
    com.shlok.ezer.contracts.CapsuleShowingOwner,
    com.shlok.ezer.contracts.ChannelTaskAccess.Owner,
    com.shlok.ezer.contracts.ConversationOps.Owner,
    com.shlok.ezer.contracts.DeskModelAccess.Owner,
    com.shlok.ezer.contracts.DeskReportingOwner,
    com.shlok.ezer.contracts.ExternalDeskOwner,
    com.shlok.ezer.contracts.McpResultStoreFactory.Owner,
    com.shlok.ezer.contracts.MiniAppsAccess.Owner,
    com.shlok.ezer.contracts.NoticeFeedAccess.Owner,
    com.shlok.ezer.contracts.NoticeHintAccess.Owner,
    com.shlok.ezer.contracts.NoticeListenerAccess.Owner,
    com.shlok.ezer.contracts.PhoneCallPortOwner,
    com.shlok.ezer.contracts.PluginTaskAccess.Owner,
    com.shlok.ezer.contracts.ProactiveNoticeOwner,
    com.shlok.ezer.contracts.SelfPortOwner,
    com.shlok.ezer.contracts.SystemPermissionAccess.Owner,
    com.shlok.ezer.contracts.TaskMemoryAccess.Owner,
    com.shlok.ezer.contracts.TaskNotificationChannels.Owner,
    com.shlok.ezer.contracts.TaskVoiceAccess.Owner,
    com.shlok.ezer.contracts.TeachBlockOwner,
    com.shlok.ezer.contracts.WebProxyOwner,
    com.shlok.ezer.contracts.WorkspaceEnvOwner,
    com.shlok.ezer.contracts.WorkspaceFiles.Owner,
    com.shlok.ezer.contracts.WorkspaceLookup.Owner,
    com.shlok.ezer.device.AndroidDeviceAccess.Owner,
    com.shlok.ezer.discord.DiscordRuntime.Owner,
    com.shlok.ezer.knowledge.FileRouteStore.Owner,
    com.shlok.ezer.mcp.McpRuntime.Owner,
    com.shlok.ezer.memory.MemoryRuntime.Owner,
    com.shlok.ezer.platform.AppInfo.Owner,
    com.shlok.ezer.plugin.PluginRegistry.Owner,
    com.shlok.ezer.proactive.ProactiveRuntime.Owner,
    com.shlok.ezer.record.DetailedTraces.Owner,
    com.shlok.ezer.record.RunRecordStore.Owner,
    com.shlok.ezer.self.SelfUi.Owner,
    com.shlok.ezer.settings.AppAccessStore.Owner,
    com.shlok.ezer.settings.ChatGptSignIns.Owner,
    com.shlok.ezer.settings.DeviceAccessSettings.Owner,
    com.shlok.ezer.settings.McpServerStore.Owner,
    com.shlok.ezer.settings.PersonaStore.Owner,
    com.shlok.ezer.settings.ProviderStore.Owner,
    com.shlok.ezer.settings.RecommendedTaskStore.Owner,
    com.shlok.ezer.settings.UsageOwner,
    com.shlok.ezer.settings.VoiceSettings.Owner,
    com.shlok.ezer.slack.SlackRuntime.Owner,
    com.shlok.ezer.task.FileChildRunStore.Owner,
    com.shlok.ezer.task.FollowUpQueue.Owner,
    com.shlok.ezer.task.OutboxOwner,
    com.shlok.ezer.task.RemoteTaskHub.Owner,
    com.shlok.ezer.task.ResourceScheduler.Owner,
    com.shlok.ezer.task.RunRecovery.Owner,
    com.shlok.ezer.task.RunStoreOwner,
    com.shlok.ezer.task.TaskCenterState.Owner,
    com.shlok.ezer.task.TaskEnvironment.Owner,
    com.shlok.ezer.task.TaskRecovery.Owner,
    com.shlok.ezer.teach.TeachRuntime.Owner,
    com.shlok.ezer.telegram.TelegramRuntime.Owner,
    com.shlok.ezer.terminal.TerminalHub.Owner,
    com.shlok.ezer.ui.components.ScreenShots.Owner,
    com.shlok.ezer.voice.SpeechSettings.Owner,
    com.shlok.ezer.voice.VoiceInput.Owner,
    com.shlok.ezer.voice.VoicePlayer.Owner,
    com.shlok.ezer.assist.EzerVoiceInteractionService.Owner,
    com.shlok.ezer.wake.WakeService.AppVisible {
    val stores: AppStores
    val services: AppServices

    override val conversations get() = stores.conversations()
    override val projects get() = stores.projects()
    override val projectEnv get() = stores.projectEnv()
    override val workspaceResolver get() = stores.workspaces()
    override val sharedDrafts get() = stores.sharedDrafts()
    override val runRecords get() = stores.runRecords()
    override val detailedTraces get() = stores.detailedTraces()
    override val runStore get() = stores.runStore()
    override val childRuns get() = stores.childRuns()
    override val outbox get() = stores.outbox()
    override val followUpQueue get() = stores.followUps()
    val handovers get() = stores.handovers()
    override val recommendedTasks get() = stores.recommendedTasks()
    override val routes get() = stores.routes()
    override val webSites get() = stores.webSites()
    override val usage get() = stores.usage()
    override val personas get() = stores.personas()
    override val appAccess get() = stores.appAccess()
    override val deviceAccessSettings get() = stores.deviceAccess()
    override val voiceSettings get() = stores.voiceSettings()
    override val speech get() = stores.speech()
    override val memory get() = stores.memory()
    override val appInfo get() = stores.appInfo()
    override val workspaceLookup get() = workspaceResolver

    override val phone get() = services.phone()
    override val webDevtools get() = services.webDevtools()
    override val phoneData get() = services.phoneData()
    override val appActions get() = services.appActions()
    override val deviceAccess get() = services.deviceAccessPort()
    val foreground get() = services.foreground()
    override val appVisible get() = foreground.visible
    val capsule get() = services.capsule()
    override val screenShots get() = services.screenShots()
    override val userScreens get() = services.userScreens()
    override val pageKeeper get() = services.pageKeeper()
    override val resources get() = services.resources()
    override val tasks get() = services.tasks()
    override val taskState get() = services.taskState()
    val taskControl get() = services.taskControl()
    override val taskRecovery get() = services.taskRecovery()
    override val runRecovery get() = services.runRecovery()
    override val remoteTasks get() = services.remoteTasks()
    override val chat get() = services.chat()
    val chatMedia get() = services.chatMedia()
    val deskTurns get() = services.deskTurns()
    val conversationDeleter get() = services.conversationDeleter()
    val projectDeleter get() = services.projectDeleter()
    override val conversationAccess get() = services.conversationAccess()
    override val workspaceFiles get() = services.workspaceFiles()
    override val sandboxTree get() = services.sandboxTree()
    override val sandboxState get() = services.sandboxState()
    override val terminals get() = services.terminals()
    override val providers get() = services.providers()
    override val chatGptSignIn get() = services.chatGptSignIn()
    override val voice get() = services.voice()
    override val voicePlayer get() = services.voicePlayer()
    override val calls get() = services.calls()
    override val callsOrNull get() = services.callsOnDemand().orNull()
    val callPort get() = services.callPort()
    override val ownerQuestions get() = services.ownerQuestions()
    override val telegram get() = services.telegram()
    override val discord get() = services.discord()
    override val slack get() = services.slack()
    override val channels get() = services.channels()
    override val mcp get() = services.mcp()
    override val mcpServers get() = services.mcpServers()
    val remoteCompanion get() = services.remoteCompanion()
    override val plugins get() = services.plugins()
    override val selfUi get() = services.selfUi()
    override val updates get() = services.updates()
    override val apkUpdater get() = services.apkUpdater()
    override val automaticUpdates get() = services.automaticUpdates()
    override val channelTaskAccess get() = services.channelTaskAccess()
    override val pluginTaskAccess get() = services.pluginTaskAccess()
    override val appLaunchPort get() = services.appLaunchPort()
    override val mcpResultStoreFactory get() = services.mcpResultStoreFactory()
    override val systemPermissionAccess get() = services.systemPermissionAccess()
    override val browserLoans get() = services.browserLoans()
    override val miniAppsAccess get() = services.miniAppsAccess()
    override val noticeHintAccess get() = services.noticeHintAccess()
    override val noticeListenerAccess get() = services.noticeListenerAccess()
    override val noticeFeedAccess get() = services.noticeFeedAccess()
    override val capsulePins get() = services.capsulePins()
    override val taskMemoryAccess get() = services.taskMemoryAccess()
    override val taskVoiceAccess get() = services.taskVoiceAccess()
    override val deskModelAccess get() = services.deskModelAccess()
    override val appAccessControl get() = services.appAccessControl()
    override val teach get() = services.teach().value
    override val teachOrNull get() = services.teach().orNull()
    override val proactive get() = services.proactive().value
    override val proactiveOrNull get() = services.proactive().orNull()
    override val desks get() = services.desks().value
    override val tabBudget get() = resources.tabBudget
    override val capsuleShowing get() = capsule.showing
    override fun assistantReady(context: android.content.Context) = com.shlok.ezer.wake.WakeService.sync(context)
}
