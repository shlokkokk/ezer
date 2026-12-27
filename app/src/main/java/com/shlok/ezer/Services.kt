package com.shlok.ezer

import android.app.ActivityManager
import android.app.Application
import com.shlok.ezer.about.ApkUpdater
import com.shlok.ezer.about.AutomaticUpdates
import com.shlok.ezer.about.UpdateChecker
import com.shlok.ezer.calls.AndroidPhoneCallPort
import com.shlok.ezer.calls.CallRuntime
import com.shlok.ezer.calls.OwnerQuestions
import com.shlok.ezer.cap.phone.PhoneServices
import com.shlok.ezer.cap.appactions.AndroidAppActions
import com.shlok.ezer.cap.phonedata.AndroidPhoneData
import com.shlok.ezer.cap.sandbox.SandboxDirs
import com.shlok.ezer.cap.sandbox.SandboxState
import com.shlok.ezer.cap.sandbox.SandboxWorkspaceFiles
import com.shlok.ezer.cap.web.PageKeeper
import com.shlok.ezer.cap.web.cdp.WebDevtools
import com.shlok.ezer.capsule.AppForeground
import com.shlok.ezer.capsule.CapsuleController
import com.shlok.ezer.channel.RemoteChannel
import com.shlok.ezer.channel.RemoteChannels
import com.shlok.ezer.chat.ConversationAccessAdapter
import com.shlok.ezer.chat.ConversationDeleter
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.chat.DeskTurns
import com.shlok.ezer.chat.ProjectDeleter
import com.shlok.ezer.chat.ProjectStore
import com.shlok.ezer.chat.RemoteConversationReader
import com.shlok.ezer.chat.UserScreenFiles
import com.shlok.ezer.chat.WorkspaceResolver
import com.shlok.ezer.chat.ui.ChatViewModel
import com.shlok.ezer.contracts.AppAccessControl
import com.shlok.ezer.contracts.AppLaunchPort
import com.shlok.ezer.contracts.BrowserLoanAccess
import com.shlok.ezer.contracts.CapsulePins
import com.shlok.ezer.contracts.ChannelTaskAccess
import com.shlok.ezer.contracts.ConversationOps
import com.shlok.ezer.contracts.DeskModelAccess
import com.shlok.ezer.contracts.McpResultStoreFactory
import com.shlok.ezer.contracts.MiniAppsAccess
import com.shlok.ezer.contracts.NoticeFeedAccess
import com.shlok.ezer.contracts.NoticeHintAccess
import com.shlok.ezer.contracts.NoticeListenerAccess
import com.shlok.ezer.contracts.PluginTaskAccess
import com.shlok.ezer.contracts.SystemPermissionAccess
import com.shlok.ezer.contracts.TaskControl
import com.shlok.ezer.contracts.TaskMemoryAccess
import com.shlok.ezer.contracts.TaskVoiceAccess
import com.shlok.ezer.contracts.WorkspaceFiles
import com.shlok.ezer.core.engine.remote.RemoteRunningView
import com.shlok.ezer.core.workspace.SandboxTree
import com.shlok.ezer.device.AndroidDeviceAccess
import com.shlok.ezer.device.DeviceProfiles
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.discord.DiscordChannel
import com.shlok.ezer.discord.DiscordRuntime
import com.shlok.ezer.frontdesk.DeskRegistry
import com.shlok.ezer.mcp.McpRuntime
import com.shlok.ezer.media.ChatMedia
import com.shlok.ezer.platform.OnDemand
import com.shlok.ezer.plugin.PluginRegistry
import com.shlok.ezer.proactive.ProactiveRuntime
import com.shlok.ezer.self.SelfUi
import com.shlok.ezer.settings.AppAccessStore
import com.shlok.ezer.settings.ChatGptSignInService
import com.shlok.ezer.settings.ChatGptSignIns
import com.shlok.ezer.settings.DeviceAccessSettings
import com.shlok.ezer.settings.KeystoreKeyCipher
import com.shlok.ezer.settings.McpServerStore
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.slack.SlackChannel
import com.shlok.ezer.slack.SlackRuntime
import com.shlok.ezer.task.FollowUpQueue
import com.shlok.ezer.task.RemoteTaskHub
import com.shlok.ezer.task.ResourceScheduler
import com.shlok.ezer.task.RunRecovery
import com.shlok.ezer.task.TaskCenterState
import com.shlok.ezer.task.TaskControlImpl
import com.shlok.ezer.task.TaskEnvironment
import com.shlok.ezer.task.TaskRecovery
import com.shlok.ezer.teach.TeachRuntime
import com.shlok.ezer.telegram.TelegramChannel
import com.shlok.ezer.telegram.TelegramRuntime
import com.shlok.ezer.telegram.TelegramStore
import com.shlok.ezer.terminal.TerminalHub
import com.shlok.ezer.ui.components.ScreenShots
import com.shlok.ezer.voice.SpeechSettings
import com.shlok.ezer.voice.VoiceInput
import com.shlok.ezer.voice.VoicePlayer
import dagger.Lazy
import dagger.Module
import dagger.Provides
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** The running [EzerApp] for the assembly functions. It sets itself when it first asks for [AppServices], the only way to them. */
@Singleton
class AppSelf @Inject constructor() {
    lateinit var app: EzerApp
}

/**
 * Every long-lived object that is not a store (those are in `Stores.kt`). Each is made once, on first use. Asking for one is what
 * makes it, so an [OnDemand] stands in where someone must be able to look without starting anything.
 */
@Module
@InstallIn(SingletonComponent::class)
internal object ServiceModule {
    @Provides @Singleton fun ezerApp(self: AppSelf): EzerApp = self.app

    // Phone and screen
    @Provides @Singleton fun phone(app: Application): PhoneServices = PhoneServices(app)
    @Provides @Singleton fun webDevtools(phone: PhoneServices): WebDevtools = WebDevtools(phone.hub::openDevtoolsSocket)
    @Provides @Singleton fun phoneData(app: Application, phone: PhoneServices): AndroidPhoneData =
        AndroidPhoneData(app, { phone.shellManager.commandRunner }, { phone.hub.shell.value })
    @Provides @Singleton fun appActions(app: Application, phone: PhoneServices): AndroidAppActions =
        AndroidAppActions(app) { phone.shellManager.commandRunner }
    @Provides @Singleton fun deviceAccessPort(app: Application, settings: DeviceAccessSettings, phone: Lazy<PhoneServices>): AndroidDeviceAccess =
        AndroidDeviceAccess(app, settings) { phone.get().hub.shell.value }
    @Provides @Singleton fun foreground(): AppForeground = AppForeground()
    @Provides @Singleton fun capsule(app: EzerApp, tasks: TaskCenterState, foreground: AppForeground, resources: ResourceScheduler): CapsuleController =
        CapsuleController(app, tasks, foreground, resources.takeoverQueue)
    @Provides @Singleton fun screenShots(app: EzerApp): ScreenShots = StoredScreenShots(app)
    @Provides @Singleton fun userScreens(files: WorkspaceFiles): UserScreenFiles = UserScreenFiles(files)
    @Provides @Singleton fun pageKeeper(app: EzerApp): PageKeeper = com.shlok.ezer.pageKeeper(app)

    // Tasks
    @Provides @Singleton fun resources(): ResourceScheduler = ResourceScheduler()
    @Provides @Singleton fun tasks(): TaskEnvironment = TaskEnvironment()
    @Provides @Singleton fun taskState(app: Application): TaskCenterState =
        TaskCenterState(app.getSystemService(ActivityManager::class.java).isLowRamDevice)
    @Provides @Singleton fun taskControl(app: Application, state: TaskCenterState, followUps: Lazy<FollowUpQueue>): TaskControl =
        TaskControlImpl(app, state) { followUps.get().cancel(it) != null }
    @Provides @Singleton fun taskRecovery(app: Application, phone: PhoneServices): TaskRecovery = TaskRecovery(app, phone.sharedShell)
    @Provides @Singleton fun runRecovery(app: EzerApp): RunRecovery = com.shlok.ezer.runRecovery(app)
    @Provides @Singleton fun remoteTasks(app: Application): RemoteTaskHub = RemoteTaskHub(app)
    @Provides @Singleton fun teach(app: Application, state: Lazy<TaskCenterState>): OnDemand<TeachRuntime> =
        OnDemand { TeachRuntime(app, state.get()) }

    // Chats
    @Provides @Singleton fun chat(app: EzerApp): ChatViewModel = chatViewModel(app)
    @Provides @Singleton fun chatMedia(app: EzerApp): ChatMedia = com.shlok.ezer.chatMedia(app)
    @Provides @Singleton fun desks(app: Application): OnDemand<DeskRegistry> = OnDemand { DeskRegistry(app) }
    @Provides @Singleton fun deskTurns(app: EzerApp): DeskTurns = com.shlok.ezer.deskTurns(app)
    @Provides @Singleton fun conversationDeleter(app: EzerApp): ConversationDeleter = com.shlok.ezer.conversationDeleter(app)
    @Provides @Singleton fun projectDeleter(app: EzerApp): ProjectDeleter = com.shlok.ezer.projectDeleter(app)
    @Provides @Singleton fun conversationAccess(app: Application, conversations: ConversationStore, screens: UserScreenFiles): ConversationOps =
        ConversationAccessAdapter(conversations, app, screens)
    @Provides @Singleton fun workspaceFiles(app: Application): WorkspaceFiles =
        SandboxWorkspaceFiles(SandboxDirs(app), WorkspaceResolver.resolver(app))
    @Provides @Singleton fun sandboxTree(): SandboxTree = SandboxTree()
    @Provides @Singleton fun sandboxState(app: Application): SandboxState = SandboxState(app)
    @Provides @Singleton fun terminals(app: Application, conversations: ConversationStore, projects: ProjectStore): TerminalHub =
        TerminalHub(app, conversations, projects)

    // Models and voice
    @Provides @Singleton fun providers(app: EzerApp): ProviderStore = providerStore(app)
    @Provides @Singleton fun chatGptSignIn(app: EzerApp): ChatGptSignIns = ChatGptSignIns(
        app.appScope,
        keepAlive = { ChatGptSignInService.start(app) },
        log = { msg, e -> EzerLog.w("EzerChatGpt", msg, e) },
    )
    @Provides @Singleton fun voice(app: Application, speech: SpeechSettings, providers: ProviderStore): VoiceInput =
        VoiceInput(app, speech, providers)
    @Provides @Singleton fun voicePlayer(app: Application): VoicePlayer = VoicePlayer(app)

    // Calls and channels
    @Provides @Singleton fun callsOnDemand(app: Application, foreground: AppForeground): OnDemand<CallRuntime> =
        OnDemand { CallRuntime(app, foreground.visible) }
    @Provides @Singleton fun calls(calls: OnDemand<CallRuntime>): CallRuntime = calls.value
    @Provides @Singleton fun callPort(calls: CallRuntime): AndroidPhoneCallPort = AndroidPhoneCallPort(calls)
    @Provides @Singleton fun ownerQuestions(app: EzerApp): OwnerQuestions = com.shlok.ezer.ownerQuestions(app)
    @Provides @Singleton fun telegram(app: Application): TelegramRuntime =
        TelegramRuntime(app, TelegramStore(File(app.filesDir, "telegram"), KeystoreKeyCipher("ezer-telegram-account")))
    @Provides @Singleton fun discord(app: Application): DiscordRuntime = DiscordRuntime(app)
    @Provides @Singleton fun slack(app: Application): SlackRuntime = SlackRuntime(app)
    @Provides @Singleton fun channels(telegram: Lazy<TelegramRuntime>, discord: Lazy<DiscordRuntime>, slack: Lazy<SlackRuntime>): RemoteChannels =
        RemoteChannels(
            listOf(
                RemoteChannel(TelegramChannel.ID) { telegram.get() },
                RemoteChannel(DiscordChannel.ID) { discord.get() },
                RemoteChannel(SlackChannel.ID) { slack.get() },
            ),
        )

    // Extensions, suggestions and updates
    @Provides @Singleton fun mcp(app: EzerApp): McpRuntime = mcpRuntime(app)
    @Provides @Singleton fun mcpServers(app: EzerApp): McpServerStore = mcpServerStore(app)
    @Provides @Singleton fun remoteCompanion(conversations: ConversationStore, tasks: Lazy<TaskCenterState>): RemoteConversationReader =
        RemoteConversationReader(conversations) {
            tasks.get().runs.value.map { RemoteRunningView.of(it.conversationId, it.shownGoal, it.state.value, it.runId.value) }
        }
    @Provides @Singleton fun plugins(app: EzerApp): PluginRegistry =
        PluginRegistry(app.filesDir, app.appScope, BuildConfig.VERSION_NAME, log = { msg, e -> EzerLog.w("EzerPlugin", msg, e) })
    @Provides @Singleton fun proactive(app: EzerApp): OnDemand<ProactiveRuntime> = OnDemand { proactiveRuntime(app) }
    @Provides @Singleton fun selfUi(): SelfUi = SelfUi()
    @Provides @Singleton fun updates(app: Application): UpdateChecker = UpdateChecker(
        File(app.filesDir, "update-v1.json"), BuildConfig.VERSION_NAME, deviceAbis = DeviceProfiles.identity.abis,
    )
    @Provides @Singleton fun apkUpdater(app: Application): ApkUpdater =
        ApkUpdater(app)
    @Provides @Singleton fun automaticUpdates(app: Application, updater: ApkUpdater): AutomaticUpdates = AutomaticUpdates(app, updater)

    // What other modules may ask the app for
    @Provides @Singleton fun channelTaskAccess(app: EzerApp): ChannelTaskAccess = AppChannelTaskAccess(app)
    @Provides @Singleton fun pluginTaskAccess(app: EzerApp): PluginTaskAccess = AppPluginTaskAccess(app)
    @Provides @Singleton fun appLaunchPort(app: EzerApp): AppLaunchPort = AppLaunchPortImpl(app)
    @Provides @Singleton fun mcpResultStoreFactory(app: EzerApp): McpResultStoreFactory = AppMcpResultStoreFactory(app)
    @Provides @Singleton fun systemPermissionAccess(app: EzerApp): SystemPermissionAccess = AppSystemPermissionAccess(app)
    @Provides @Singleton fun browserLoans(): BrowserLoanAccess = AppBrowserLoans()
    @Provides @Singleton fun miniAppsAccess(app: EzerApp): MiniAppsAccess = AppMiniAppsAccess(app)
    @Provides @Singleton fun noticeHintAccess(app: EzerApp): NoticeHintAccess = AppNoticeHintAccess(app)
    @Provides @Singleton fun noticeListenerAccess(): NoticeListenerAccess = AppNoticeListenerAccess()
    @Provides @Singleton fun noticeFeedAccess(): NoticeFeedAccess = AppNoticeFeedAccess()
    @Provides @Singleton fun capsulePins(app: EzerApp): CapsulePins = appCapsulePins(app)
    @Provides @Singleton fun taskMemoryAccess(app: EzerApp): TaskMemoryAccess = AppTaskMemoryAccess(app)
    @Provides @Singleton fun taskVoiceAccess(): TaskVoiceAccess = AppTaskVoiceAccess()
    @Provides @Singleton fun deskModelAccess(): DeskModelAccess = AppDeskModelAccess()
    @Provides @Singleton fun appAccessControl(access: Lazy<AppAccessStore>): AppAccessControl = AppAccessGate(access)
}

/** How [AppOwners] reads the services. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface AppServices {
    fun self(): AppSelf
    fun phone(): PhoneServices
    fun webDevtools(): WebDevtools
    fun phoneData(): AndroidPhoneData
    fun appActions(): AndroidAppActions
    fun deviceAccessPort(): AndroidDeviceAccess
    fun foreground(): AppForeground
    fun capsule(): CapsuleController
    fun screenShots(): ScreenShots
    fun userScreens(): UserScreenFiles
    fun pageKeeper(): PageKeeper
    fun resources(): ResourceScheduler
    fun tasks(): TaskEnvironment
    fun taskState(): TaskCenterState
    fun taskControl(): TaskControl
    fun taskRecovery(): TaskRecovery
    fun runRecovery(): RunRecovery
    fun remoteTasks(): RemoteTaskHub
    fun teach(): OnDemand<TeachRuntime>
    fun chat(): ChatViewModel
    fun chatMedia(): ChatMedia
    fun desks(): OnDemand<DeskRegistry>
    fun deskTurns(): DeskTurns
    fun conversationDeleter(): ConversationDeleter
    fun projectDeleter(): ProjectDeleter
    fun conversationAccess(): ConversationOps
    fun workspaceFiles(): WorkspaceFiles
    fun sandboxTree(): SandboxTree
    fun sandboxState(): SandboxState
    fun terminals(): TerminalHub
    fun providers(): ProviderStore
    fun chatGptSignIn(): ChatGptSignIns
    fun voice(): VoiceInput
    fun voicePlayer(): VoicePlayer
    fun calls(): CallRuntime
    fun callsOnDemand(): OnDemand<CallRuntime>
    fun callPort(): AndroidPhoneCallPort
    fun ownerQuestions(): OwnerQuestions
    fun telegram(): TelegramRuntime
    fun discord(): DiscordRuntime
    fun slack(): SlackRuntime
    fun channels(): RemoteChannels
    fun mcp(): McpRuntime
    fun mcpServers(): McpServerStore
    fun remoteCompanion(): RemoteConversationReader
    fun plugins(): PluginRegistry
    fun proactive(): OnDemand<ProactiveRuntime>
    fun selfUi(): SelfUi
    fun updates(): UpdateChecker
    fun apkUpdater(): ApkUpdater
    fun automaticUpdates(): AutomaticUpdates
    fun channelTaskAccess(): ChannelTaskAccess
    fun pluginTaskAccess(): PluginTaskAccess
    fun appLaunchPort(): AppLaunchPort
    fun mcpResultStoreFactory(): McpResultStoreFactory
    fun systemPermissionAccess(): SystemPermissionAccess
    fun browserLoans(): BrowserLoanAccess
    fun miniAppsAccess(): MiniAppsAccess
    fun noticeHintAccess(): NoticeHintAccess
    fun noticeListenerAccess(): NoticeListenerAccess
    fun noticeFeedAccess(): NoticeFeedAccess
    fun capsulePins(): CapsulePins
    fun taskMemoryAccess(): TaskMemoryAccess
    fun taskVoiceAccess(): TaskVoiceAccess
    fun deskModelAccess(): DeskModelAccess
    fun appAccessControl(): AppAccessControl
}
