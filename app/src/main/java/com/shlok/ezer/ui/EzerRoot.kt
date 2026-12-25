package com.shlok.ezer.ui

import com.shlok.ezer.ui.components.NavSlide
import com.shlok.ezer.ui.components.PageBack
import com.shlok.ezer.ui.components.rememberPageStates
import android.os.Build
import com.shlok.ezer.platform.InAppLinks
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import com.shlok.ezer.BuildConfig
import com.shlok.ezer.EzerRootHost
import com.shlok.ezer.platform.EzerLinks
import com.shlok.ezer.about.ReleaseInfo
import com.shlok.ezer.about.StarPromptPolicy
import com.shlok.ezer.about.StarPromptState
import com.shlok.ezer.about.ui.AboutScreen
import com.shlok.ezer.about.ui.LicensesScreen
import com.shlok.ezer.about.ui.StarPromptDialog
import com.shlok.ezer.about.ui.UpdateReadyCapsule
import com.shlok.ezer.about.ui.UpdateSheet
import com.shlok.ezer.backup.BackupRestoreGate
import com.shlok.ezer.backup.ui.BackupRestoredDialog
import com.shlok.ezer.browser.UserBrowser
import com.shlok.ezer.browser.ui.BrowserScreen
import com.shlok.ezer.calls.activeVoiceProfile
import com.shlok.ezer.calls.ui.CallModeScreen
import com.shlok.ezer.calls.ui.CallSettingsScreen
import com.shlok.ezer.cap.phone.PhoneServices
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.chat.SharedDraft
import com.shlok.ezer.chat.ui.AttachFiles
import com.shlok.ezer.chat.ui.ChatScreen
import com.shlok.ezer.chat.ui.ChatWithDrawer
import com.shlok.ezer.chat.ui.SourceScreen
import com.shlok.ezer.chat.ui.SourceViewModel
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.files.ui.FileLibraryScreen
import com.shlok.ezer.memory.MemoryRuntime
import com.shlok.ezer.memory.ui.MemoryDataScreen
import com.shlok.ezer.memory.ui.MemoryPart
import com.shlok.ezer.memory.ui.rememberMemoryViewModel
import com.shlok.ezer.platform.AppLabels
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.settings.Prerequisites
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.SystemStatusMonitor
import com.shlok.ezer.settings.ui.Fix
import com.shlok.ezer.settings.ui.PersonaScreen
import com.shlok.ezer.settings.ui.PhoneSetupScreen
import com.shlok.ezer.settings.ui.SettingsPage
import com.shlok.ezer.settings.ui.SettingsRoute
import com.shlok.ezer.settings.ui.SettingsScreen
import com.shlok.ezer.settings.ui.UsageScreen
import com.shlok.ezer.settings.ui.models.ImageModelScreen
import com.shlok.ezer.settings.ui.models.ModelSetupScreen
import com.shlok.ezer.settings.ui.models.ModelsScreen
import com.shlok.ezer.settings.ui.models.VideoModelScreen
import com.shlok.ezer.contracts.Onboarding
import com.shlok.ezer.setup.ui.OnboardingState
import com.shlok.ezer.contracts.OnboardingStep
import com.shlok.ezer.setup.ui.WelcomeScreen
import com.shlok.ezer.task.modelSwitches
import com.shlok.ezer.task.screenConversations
import com.shlok.ezer.task.ui.PlansScreen
import com.shlok.ezer.task.ui.RunTimelineScreen
import com.shlok.ezer.task.ui.RunTimelineViewModel
import com.shlok.ezer.task.ui.TaskPlaybackScreen
import com.shlok.ezer.task.ui.TaskReportScreen
import com.shlok.ezer.task.ui.TaskReportViewModel
import com.shlok.ezer.teach.ui.TeachScreen
import com.shlok.ezer.ui.components.SubPage
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.voice.ui.RealtimeVoiceScreen
import com.shlok.ezer.voice.ui.SpeechModelScreen
import com.shlok.ezer.voice.ui.VoiceCatalogScreen
import com.shlok.ezer.voice.ui.VoiceModelScreen
import com.shlok.ezer.voice.ui.VoiceServicesScreen
import com.shlok.ezer.voicecall.VoiceCallService
import com.shlok.ezer.voicecall.ui.VoiceCallBar
import com.shlok.ezer.voicecall.ui.VoiceCallDeps
import com.shlok.ezer.voicecall.ui.VoiceCallHost
import com.shlok.ezer.voicecall.ui.VoiceCallScreen
import com.shlok.ezer.voicecall.ui.liveCall
import com.shlok.ezer.voicecall.ui.rememberVoiceCallController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.app
import com.shlok.ezer.strings.memory
import com.shlok.ezer.strings.design

@Composable
internal fun EzerRoot(
    app: EzerRootHost,
    store: ProviderStore,
    monitor: SystemStatusMonitor,
    activityFix: (Fix) -> Unit,
    requestedConversation: String?,
    onConversationOpened: () -> Unit,
    requestedCalls: Boolean,
    requestedCallHistoryId: String?,
    onCallsOpened: () -> Unit,
    voiceCallSignal: Int,
    sharedDraft: SharedDraftRequest?,
    onSharedDraftOpened: (Boolean, SharedDraft) -> Unit,
    openTeach: Boolean,
    onTeachOpened: () -> Unit,
    requestedCallStandby: Boolean = false,
    onCallStandbyOpened: () -> Unit = {},
    openCapsuleSettings: Boolean = false,
    onCapsuleSettingsOpened: () -> Unit = {},
    keyShortcut: KeyShortcut? = null, onKeyShortcutDone: () -> Unit = {},
    requestedNewChat: Boolean = false,
    onNewChatOpened: () -> Unit = {},
) {
    val context = LocalContext.current
    val nav = rememberNavStack(AppRoute.Chat)
    var onboarding by rememberSaveable { mutableStateOf<OnboardingStep?>(null) }
    var starPrompt by remember { mutableStateOf(false) }
    var starAwaitingReturn by remember { mutableStateOf(false) }
    LaunchedEffect(nav.current.name) { com.shlok.ezer.diag.EzerLog.i("EzerPage", nav.current.name) }
    LaunchedEffect(nav.current) {
        if (starAwaitingReturn && nav.current == AppRoute.Chat) {
            starPrompt = true
            starAwaitingReturn = false
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (starAwaitingReturn && nav.current == AppRoute.Chat) {
            starPrompt = true
            starAwaitingReturn = false
        }
    }
    val onFix: (Fix) -> Unit = { fix ->
        when (fix) {
            Fix.AddModel -> nav.push(AppRoute.Models)
            Fix.OpenPhoneSetup, Fix.RepairPhoneHelper -> nav.push(AppRoute.PhoneSetup(repair = fix == Fix.RepairPhoneHelper))
            Fix.OpenPhoneHelper -> nav.push(AppRoute.Settings(SettingsPage.PhoneOps))
            else -> activityFix(fix)
        }
    }
    val status by monitor.status.collectAsStateWithLifecycle()
    val roles by store.roles.collectAsStateWithLifecycle()
    val hasMain = roles.hasMain
    val check = Prerequisites.check(status, hasMain)
    val personasOn = FeatureFlags.get(context).persona()
    var localVoiceCall by remember { mutableIntStateOf(0) }
    val voiceCallScope = rememberCoroutineScope()
    val voiceCallResumed = remember { MutableStateFlow(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { voiceCallResumed.value = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { voiceCallResumed.value = false }
    val voiceCallDeps = remember(app) {
        VoiceCallDeps(
            context = context,
            scope = voiceCallScope,
            appScope = app.appScope,
            profile = { app.calls.activeVoiceProfile() },
            credentials = { app.calls.voiceProfiles.credentials(it) },
            foregroundResumed = voiceCallResumed,
            desks = app.desks,
            conversationId = { app.chat.ui.value.conversationId },
            newConversation = { app.chat.claimConversation() },
            deskParent = { ConversationStore.shared(context).availableDeskParent(it) },
            turns = { ConversationStore.shared(context).turns(it) },
            appendTurn = { id, turn -> withContext(Dispatchers.IO) { ConversationStore.shared(context).append(id, turn) } },
            recordCall = { id, call -> withContext(Dispatchers.IO) { ConversationStore.shared(context).recordCall(id, call) } },
            attachService = { VoiceCallService.attach(context, it) },
            persona = { com.shlok.ezer.frontdesk.deskPersona(context, app.personas) },
            openConversation = { id ->
                app.chat.openConversation(id)
                nav.reset()
            },
            openRun = { id -> nav.push(AppRoute.Run(id)) },
            calls = { ConversationStore.shared(context).observeCalls(it) },
            openCallRecord = { id, callId ->
                app.chat.openConversationAt(id, com.shlok.ezer.chat.ChatTarget.Call(callId))
                nav.reset()
            },
            liveRun = { id -> app.taskState.run(id)?.runId?.value },
            screens = app.taskState.screenConversations(app.appScope),
            frames = { id -> app.taskState.run(id)?.frames },
            meter = { ConversationStore.shared(context).meter(it) },
        )
    }
    val voiceCall = rememberVoiceCallController(voiceCallDeps)
    val updateState by app.updates.state.collectAsStateWithLifecycle()
    val autoUpdate by app.automaticUpdates.enabled.collectAsStateWithLifecycle()
    val readyUpdate by app.automaticUpdates.ready.collectAsStateWithLifecycle()
    LaunchedEffect(requestedConversation) {
        if (requestedConversation != null) {
            app.chat.openRequestedOrTell(context, requestedConversation)
            nav.reset()
            onConversationOpened()
        }
    }
    KeyShortcutEffect(keyShortcut, settingUp = onboarding != null, nav, app.chat, onKeyShortcutDone)
    LaunchedEffect(requestedNewChat) {
        if (requestedNewChat) {
            app.chat.newChatToWriteIn()
            nav.reset()
            onNewChatOpened()
        }
    }
    LaunchedEffect(requestedCalls, requestedCallHistoryId) {
        if (requestedCalls) {
            nav.push(AppRoute.Calls(requestedCallHistoryId))
            onCallsOpened()
        }
    }
    LaunchedEffect(requestedCallStandby) {
        if (requestedCallStandby) nav.bringToTop(AppRoute.Calls())
    }
    LaunchedEffect(Unit) {
        val state = StarPromptState(context)
        val current = BuildConfig.VERSION_CODE
        val existing = store.roles.value.hasMain
        if (StarPromptPolicy.shouldShow(state.starred(), state.lastVersion(), current, existing)) {
            state.markShown(current)
            starPrompt = true
        } else if (!state.starred() && state.lastVersion() == 0) {
            state.markShown(current)
        }
    }
    LaunchedEffect(sharedDraft) {
        val draft = sharedDraft?.draft
        if (draft != null) {
            val accepted = app.chat.openSharedDraft(
                draft,
                inCurrentConversation = sharedDraft.inCurrentConversation,
                rejected = sharedDraft.rejected,
                overLimit = sharedDraft.overLimit,
            )
            if (accepted) nav.reset()
            onSharedDraftOpened(accepted, draft)
        }
    }
    suspend fun openSelfFile(file: com.shlok.ezer.self.SelfFileRequest) {
        if (!AttachFiles.openSent(context, file.conversationId, file.path)) {
            context.showNotice(S.app.selfFileFailed)
        }
    }
    fun openSelfUrl(url: String, newTab: Boolean = false, show: Boolean = true) {
        nav.push(AppRoute.Browser)
        val browser = UserBrowser.of(context)
        val error = if (newTab) browser.openInNewTab(url, select = show) else browser.open(url)
        error?.let { context.showNotice(S.app.selfBrowserFailed) }
    }
    fun openSelfLogin(host: String) {
        nav.push(AppRoute.Browser)
        UserBrowser.of(context).openFavorite(com.shlok.ezer.browser.FavoriteSite(host, loggedIn = false))
            ?.let { context.showNotice(S.app.selfBrowserFailed) }
    }
    var browserReturn by remember { mutableStateOf(false) }
    // Up here, because a link in one of them opens a page: the sheet has to go, or the page opens behind it.
    var updateSheet by remember { mutableStateOf(false) }
    var installUpdate by remember { mutableStateOf<ReleaseInfo?>(null) }
    DisposableEffect(Unit) {
        val open: (String) -> Boolean = { url ->
            browserReturn = true
            updateSheet = false
            installUpdate = null
            openSelfUrl(url, newTab = true)
            true
        }
        InAppLinks.open = open
        onDispose { if (InAppLinks.open === open) InAppLinks.open = null }
    }
    val selfRequest by app.selfUi.request.collectAsStateWithLifecycle()
    LaunchedEffect(selfRequest?.id) {
        val r = selfRequest ?: return@LaunchedEffect
        // Exactly one of these runs: the first that is set.
        r.url?.let { openSelfUrl(it, r.newTab, r.show) }
            ?: r.loginHost?.let { openSelfLogin(it) }
            ?: r.file?.let { openSelfFile(it) }
            ?: r.screen?.let { nav.push(it.route()) }
        app.selfUi.consumed(r.id)
    }
    val release = remember { Build.VERSION.RELEASE }
    val memoryRuntime = remember { MemoryRuntime.of(context) }
    val phoneSetup = remember { PhoneServices.of(context).setupPrompt }
    val openMemory by memoryRuntime.openRequest.collectAsStateWithLifecycle()
    LaunchedEffect(openMemory) { if (openMemory != null) nav.push(AppRoute.Skills) }
    LaunchedEffect(openTeach) {
        if (openTeach) {
            nav.push(AppRoute.Teach)
            onTeachOpened()
        }
    }
    LaunchedEffect(openCapsuleSettings) {
        if (openCapsuleSettings) {
            nav.push(AppRoute.Settings(SettingsPage.Capsule))
            onCapsuleSettingsOpened()
        }
    }
    val onboardingState = remember { OnboardingState(context) }
    val settingsNavigator = remember(nav, app) {
        ShellSettingsNavigator(nav, filesConversation = { app.chat.ui.value.conversationId }, openConversation = { app.chat.openConversation(it) })
    }
    OpensSettingsPaths(nav, setup = onboarding != null, settingsNavigator)
    fun onboardingInputs() = Onboarding.Inputs(
        hasMainModel = store.roles.value.hasMain,
        modelSetupDone = onboardingState.modelSetupDone(),
        phoneNeeded = status.builtinShell != BuiltinShellStatus.Running && status.sdkInt >= Prerequisites.MIN_SDK,
        phoneGuideSeen = phoneSetup.guideSeen(),
        welcomeSeen = onboardingState.welcomeSeen(),
    )
    fun goOnboarding(step: OnboardingStep?) {
        onboarding = step
        when (step) {
            OnboardingStep.Welcome -> nav.show(AppRoute.Welcome)
            OnboardingStep.Model -> nav.show(AppRoute.ModelSetup)
            OnboardingStep.Phone -> nav.show(AppRoute.PhoneSetup())
            null -> nav.reset()
        }
    }
    LaunchedEffect(Unit) {
        if (onboarding == null && requestedConversation == null) {
            Onboarding.start(onboardingInputs())?.let(::goOnboarding)
        }
    }
    val phoneSetupNeed by phoneSetup.needed.collectAsStateWithLifecycle()
    val back: () -> Unit = { nav.back() }
    val screenStates = rememberPageStates(keep = { it == AppRoute.Chat.name })
    val sidebarPage = nav.current in setOf(AppRoute.Chat, AppRoute.Plans, AppRoute.Browser)
    val liveCall = voiceCall.liveCall()
    val callBar = liveCall != null && nav.current != AppRoute.VoiceCall
    Column(Modifier.fillMaxSize()) {
    if (callBar && liveCall != null) VoiceCallBar(liveCall) { nav.bringToTop(AppRoute.VoiceCall) }
    Box(Modifier.weight(1f).fillMaxWidth().then(if (callBar) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)) {
    AdaptiveWindow(navigation = sidebarPage) {
        val openDrawerAction = remember { arrayOf<() -> Unit>({}) }
        val movablePage = remember { movableContentOf<@Composable () -> Unit> { body -> body() } }
        val page: @Composable () -> Unit = {
            val openDrawer: () -> Unit = { openDrawerAction[0]() }
    NavSlide(
        nav.stack, depth = { it.size }, states = screenStates, pageKey = ::savedPlace,
        back = if (nav.canGoBack) PageBack(nav.stack.dropLast(1)) { nav.back() } else null,
    ) { stack ->
    val route = stack.last()
    when (route) {
        is AppRoute.PhoneSetup -> PhoneSetupScreen(status, route.repair, onFix, onboarding = onboarding == OnboardingStep.Phone,
            diagnostics = { inputs, close -> com.shlok.ezer.PhoneSetupDiagnostics(status, inputs, close) }) {
            phoneSetup.markGuideSeen()
            if (onboarding == OnboardingStep.Phone) goOnboarding(null) else nav.back()
        }
        AppRoute.Welcome -> WelcomeScreen {
            onboardingState.markWelcomeSeen()
            goOnboarding(OnboardingStep.Model)
        }
        AppRoute.ModelSetup -> {
            val inOnboarding = onboarding == OnboardingStep.Model
            ModelSetupScreen(
                store, onboarding = inOnboarding,
                onBack = { if (inOnboarding) goOnboarding(OnboardingStep.Welcome) else nav.back() },
                onDone = {
                    if (inOnboarding) {
                        onboardingState.markModelSetupDone()
                        goOnboarding(Onboarding.next(OnboardingStep.Model, onboardingInputs()))
                    } else nav.back()
                },
            )
        }
        AppRoute.Chat -> {
            LifecycleStartEffect(Unit) {
                app.chat.refresh()
                onStopOrDispose {}
            }
            LifecycleStartEffect(route) {
                app.chat.pageShown(route == AppRoute.Chat)
                onStopOrDispose { app.chat.pageShown(false) }
            }
            Box(Modifier.fillMaxSize()) {
                    val readyRelease = readyUpdate?.takeIf { autoUpdate && it.apkUrl == updateState.update?.apkUrl }
                    Box(Modifier.fillMaxSize()) {
                        ChatScreen(
                            vm = app.chat,
                            check = check,
                            frames = app.taskState.frames,
                            webOpen = app.tasks.webScreenOpen,
                            pipInput = app.taskState.pipInput,
                            screens = remember(app) { app.taskState.screenConversations(app.appScope) },
                            switches = remember(app) { app.taskState.modelSwitches(app.appScope) },
                            pipSoundOn = app.taskState.pipSoundOn,
                            reduceMotion = EzerTheme.reduceMotion,
                            onOpenDrawer = openDrawer,
                            openSettings = { nav.push(AppRoute.Settings()) },
                            openUsage = { nav.push(AppRoute.Usage) },
                            onOpenBrowser = { nav.push(AppRoute.Browser) },
                            openRun = { nav.push(AppRoute.Run(it)) },
                            phoneSetupNeed = (if (status.builtinShell != BuiltinShellStatus.Running) phoneSetupNeed else null),
                            openPhoneSetup = { onFix(Fix.OpenPhoneSetup) },
                            voice = app.voice,
                            openSpeechModel = { nav.push(AppRoute.SpeechModel) },
                            openVoicePacks = { nav.push(AppRoute.VoicePacks) },
                            onOpenTeach = { hint ->
                                app.teach.prefill(hint)
                                nav.push(AppRoute.Teach)
                            },
                            onVoiceCall = { localVoiceCall++ },
                            openDeskRun = { id, phase ->
                                voiceCallScope.launch {
                                    val live = app.taskState.run(id)?.runId?.value
                                    val run = withContext(Dispatchers.IO) {
                                        com.shlok.ezer.voicecall.VoiceCallTaskLink.runFor(phase, live) { ConversationStore.shared(context).turns(id) }
                                    }
                                    if (run == null) app.chat.openConversation(id) else nav.push(AppRoute.Run(run))
                                }
                            },
                            openCallSettings = { nav.push(AppRoute.CallMode) },
                            saveTaskDialog = { store, prompt, onDismiss ->
                                com.shlok.ezer.task.ui.RecommendedTaskDialog(store, initial = null, onDismiss = onDismiss, seedPrompt = prompt)
                            },
                            fillTaskDialog = { title, prompt, onDismiss, onFill ->
                                com.shlok.ezer.task.ui.TaskFillDialog(title, prompt, onDismiss = onDismiss, onFill = onFill)
                            },
                        )
                    }
                    readyRelease?.let { release ->
                        UpdateReadyCapsule(
                            release,
                            onInstall = {
                                installUpdate = release
                                app.automaticUpdates.dismiss(release)
                            },
                            onTimeout = { app.automaticUpdates.dismiss(release) },
                            onDisable = { app.automaticUpdates.setEnabled(false) },
                            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 54.dp),
                        )
                    }
                    installUpdate?.let { release ->
                        UpdateSheet(release, BuildConfig.VERSION_NAME, BuildConfig.BETA,
                            onOpenUrl = { openInBrowser(context, it) }, onDismiss = { installUpdate = null })
                    }
                }
        }
        is AppRoute.Settings -> {
            val settingsSlots = com.shlok.ezer.rememberEzerSettingsSlots(context, onFix)
            SettingsScreen(store, status, release, onFix, onBack = back, onOpenMemory = { nav.push(AppRoute.Memory) }, onOpenSkills = { nav.push(AppRoute.Skills) },
                onUseSavedTask = { prompt -> if (app.chat.openSharedDraft(SharedDraft("", prompt), inCurrentConversation = false)) nav.reset() },
                onOpenConversation = { app.chat.openConversation(it); nav.reset() },
                onOpenModels = { nav.push(AppRoute.Models) },
                onOpenFiles = { nav.push(AppRoute.Files(app.chat.ui.value.conversationId)) },
                onOpenPlans = { nav.push(AppRoute.Plans) },
                onOpenMiniApps = { nav.push(AppRoute.MiniApps) },
                onOpenPersonas = if (personasOn) ({ nav.push(AppRoute.Persona) }) else null,
                updateVersion = updateState.update?.version, onOpenAbout = { nav.push(AppRoute.About) },
                mcpServers = app.mcpServers,
                openPage = route.open, openFocus = route.focus, onPageOpened = { nav.settle(route, AppRoute.Settings()) },
                onOpenModelRoute = { settingsNavigator.open(SettingsRoute.ModelRoute(it)) },
                navigator = settingsNavigator,
                slots = settingsSlots,
            )
        }
        AppRoute.Models -> ModelsScreen(store, onBack = back, onOpenImage = { nav.push(AppRoute.ImageModel) }, onOpenVideo = { nav.push(AppRoute.VideoModel) }, onOpenUsage = { nav.push(AppRoute.Usage) }, onOpenVoiceCatalog = { nav.push(AppRoute.VoiceServices) },
            onOpenWebSearch = { nav.push(AppRoute.Settings(SettingsPage.WebSearch)) })
        AppRoute.VoiceModel -> VoiceModelScreen(store, onBack = back, onAsk = { ask ->
            com.shlok.ezer.settings.ui.models.VendorDirectoryRequest.pending.value = ask
            nav.push(AppRoute.Models)
        })
        AppRoute.VoiceCall -> VoiceCallScreen(voiceCall, onGone = { nav.leave(AppRoute.VoiceCall) })
        AppRoute.CallMode -> CallModeScreen(onBack = back, onOpenStt = { nav.push(AppRoute.SpeechModel) }, onOpenThink = { nav.push(AppRoute.CallThink) }, onOpenTts = { nav.push(AppRoute.VoiceModel) }, onOpenRealtime = { nav.push(AppRoute.RealtimeVoice) })
        AppRoute.CallThink -> com.shlok.ezer.calls.ui.CallThinkScreen(store, onBack = back, onOpenModels = { nav.push(AppRoute.Models) })
        AppRoute.RealtimeVoice -> RealtimeVoiceScreen(store, onBack = back, onOpenCalls = { nav.push(AppRoute.Calls()) }, onOpenServices = { nav.push(AppRoute.VoiceServices) })
        AppRoute.VoiceServices -> VoiceServicesScreen(store, onBack = back, onOpenCustom = { nav.push(AppRoute.VoiceCatalog) })
        AppRoute.VoiceCatalog -> VoiceCatalogScreen(com.shlok.ezer.voice.model.VoiceModelEnvironment.get(context), onBack = back)
        AppRoute.ImageModel -> ImageModelScreen(store, onBack = back, onAsk = { ask ->
            com.shlok.ezer.settings.ui.models.VendorDirectoryRequest.pending.value = ask
            nav.push(AppRoute.Models)
        })
        AppRoute.VideoModel -> VideoModelScreen(store, onBack = back, onAsk = { ask ->
            com.shlok.ezer.settings.ui.models.VendorDirectoryRequest.pending.value = ask
            nav.push(AppRoute.Models)
        })
        AppRoute.Persona -> if (personasOn) PersonaScreen(app.personas, onBack = back) else LaunchedEffect(Unit) { nav.back() }
        AppRoute.Usage -> UsageScreen(app.usage, store, onBack = back)
        AppRoute.SpeechModel -> SpeechModelScreen(store, onBack = back, onOpenVoicePacks = { nav.push(AppRoute.VoicePacks) }, onAsk = { ask ->
            com.shlok.ezer.settings.ui.models.VendorDirectoryRequest.pending.value = ask
            nav.push(AppRoute.Models)
        })
        AppRoute.VoicePacks -> com.shlok.ezer.voice.ui.VoicePacksScreen(onBack = back)
        AppRoute.MiniApps -> {
            val draft = S.app.miniappNewDraft
            com.shlok.ezer.miniapp.ui.MiniAppsPage(onBack = back, onNew = {
                if (app.chat.openSharedDraft(SharedDraft("", draft), inCurrentConversation = false)) nav.reset()
            })
        }
        AppRoute.About -> AboutScreen(
            versionName = BuildConfig.VERSION_NAME, build = BuildConfig.GIT_HASH, beta = BuildConfig.BETA,
            update = updateState,
            issueUrl = remember {
                val d = com.shlok.ezer.device.DeviceProfiles.identity
                EzerLinks.issueUrl(
                    EzerLinks.Device(d.manufacturer, d.model, d.androidRelease, d.sdk, BuildConfig.VERSION_NAME, BuildConfig.GIT_HASH),
                )
            },
            onCheck = app.updates::checkInBackground,
            autoUpdate = autoUpdate,
            onAutoUpdate = app.automaticUpdates::setEnabled,
            onOpenUrl = { openInBrowser(context, it) },
            onOpenRepo = { openGitHub(context, EzerLinks.REPO) },
            onOpenLicense = { nav.push(AppRoute.License) },
            onBack = back,
            diagnostics = {
                com.shlok.ezer.renderDiagnostics(context, status)
            },
        )
        AppRoute.License -> LicensesScreen(onBack = back)
        AppRoute.Browser -> {
            val browser = remember { UserBrowser.of(context) }
            BrowserScreen(
                browser, onBack = { browserReturn = false; back() },
                newPageAsk = { ctx, scope -> com.shlok.ezer.EzerPageAsk(ctx, browser, scope) },
                returnOnClose = browserReturn,
            )
        }
        is AppRoute.Files -> FileLibraryScreen(app.chat, route.conversation, route.fromDrawer, onBack = back, onAdded = { id ->
            app.chat.openConversation(id)
            val opened = app.chat.ui.value.conversationId == id
            if (opened) nav.reset()
            opened
        }, onOpenSource = { id, target ->
            app.chat.openConversationAt(id, target)
            val opened = app.chat.ui.value.conversationId == id
            if (opened) nav.reset()
            opened
        })
        AppRoute.Memory, AppRoute.Skills -> {
            val part = if (route == AppRoute.Skills) MemoryPart.Skills else MemoryPart.Memory
            val vm by rememberMemoryViewModel(memoryRuntime)
            val closeMemory: () -> Unit = { memoryRuntime.requestOpen(null); nav.back() }
            vm?.let { m ->
                MemoryDataScreen(
                    m, part = part,
                    onBack = closeMemory,
                    importRequest = openMemory?.import.takeIf { part == MemoryPart.Skills },
                    onTeach = { app.teach.prefill(""); nav.push(AppRoute.Teach) },
                )
            } ?: run {
                BackHandler(onBack = closeMemory)
                val title = when {
                    part == MemoryPart.Memory -> S.design.memoryMemory
                    openMemory?.import == null -> S.design.memorySkills
                    else -> S.memory.skillsImport
                }
                SubPage(title, closeMemory) { com.shlok.ezer.ui.components.LoadingNote() }
            }
        }
        is AppRoute.Run -> {
            val id = route.runId
            val vm = remember(id) { RunTimelineViewModel(
                app.runRecords, id, resolveMemory = app.chat::usedMemoryTexts,
                alive = { run -> app.taskState.runs.value.any { r -> r.runId.value == run } },
            ) }
            RunTimelineScreen(vm, back, { nav.push(AppRoute.Report(id)) }, { nav.push(AppRoute.Playback(id)) }, { nav.push(AppRoute.Source(id)) })
        }
        is AppRoute.Report -> {
            val id = route.runId
            TaskReportScreen(remember(id) { TaskReportViewModel(app.runRecords, id) }, back,
                onReplay = { nav.push(AppRoute.Playback(id, it)) }, onTimeline = { nav.bringToTop(AppRoute.Run(id)) }, undo = remember { com.shlok.ezer.EzerReceiptUndo(context) })
        }
        is AppRoute.Playback ->
            TaskPlaybackScreen(remember(route.runId) { TaskReportViewModel(app.runRecords, route.runId) }, route.screenshotId, back)
        is AppRoute.Source ->
            SourceScreen(remember(route.runId) { SourceViewModel(app.runRecords, route.runId, null) { AppLabels.label(context, it) } }, back)
        AppRoute.Plans -> PlansScreen(context, onBack = back, onOpenConversation = {
            app.chat.openConversation(it)
            nav.reset()
        }, onOpenScreenOff = {
            nav.push(AppRoute.Settings(SettingsPage.PhoneOps, com.shlok.ezer.contracts.SettingsFocusKey.LOCK_SCREEN_TASKS))
        })
        AppRoute.Teach -> TeachScreen(
            app.teach,
            onBack = { nav.back() },
            onBackToChat = nav::reset,
        )
        is AppRoute.Calls -> CallSettingsScreen(app.calls, onBack = back, initialHistoryCallId = route.historyCallId,
            openStandbyChecklist = requestedCallStandby, onStandbyChecklistOpened = onCallStandbyOpened,
            onOpenVoiceCatalog = { nav.push(AppRoute.VoiceServices) },
            onOpenPermission = { nav.push(AppRoute.Settings(SettingsPage.Permissions, it)) })
    }
    }
        }
        val permanent = LocalAdaptiveLayout.current.hasNavigation
        if (nav.current == AppRoute.Chat || (permanent && sidebarPage)) {
            fun openFromSidebar(route: AppRoute) {
                if (permanent && nav.current != AppRoute.Chat) nav.reset()
                nav.pushFromDrawer(route)
            }
            val openPage by androidx.compose.runtime.rememberUpdatedState<(AppRoute) -> Unit>(::openFromSidebar)
            val elsewhere: suspend () -> List<com.shlok.ezer.chat.ui.Elsewhere> = remember(app, nav) {
                { com.shlok.ezer.elsewhereOf(context, { openPage(it) }) { id, at -> nav.reset(); app.chat.openConversationAt(id, at) } }
            }
            val facts: suspend () -> com.shlok.ezer.chat.ui.BoardFacts = remember(app) { { com.shlok.ezer.boardFactsOf(context, app.callsOrNull) } }
            CompositionLocalProvider(com.shlok.ezer.chat.ui.LocalElsewhere provides elsewhere, com.shlok.ezer.chat.ui.LocalBoardFacts provides facts) { ChatWithDrawer(
                vm = app.chat,
                check = check,
                reduceMotion = EzerTheme.reduceMotion,
                conversations = { ConversationStore.shared(context).list(includeArchived = true) },
                conversationChanges = ConversationStore.shared(context).changes,
                conversationTitle = { ConversationStore.shared(context).title(it) },
                search = ConversationStore.shared(context).search,
                onSettings = { openFromSidebar(AppRoute.Settings()) },
                onAbout = { openFromSidebar(AppRoute.About) },
                onUpdate = updateState.update?.let { { updateSheet = true } },
                reopen = nav.reopenDrawer,
                onReopened = nav::drawerReopened,
                onRegularChat = nav::reset,
                resetKey = nav.resetSerial,
                onPlans = { openFromSidebar(AppRoute.Plans) },
                onMiniApps = { openFromSidebar(AppRoute.MiniApps) },
                onFiles = { openFromSidebar(AppRoute.Files(app.chat.ui.value.conversationId, fromDrawer = true)) },
                onSavedTasks = { openFromSidebar(AppRoute.Settings(SettingsPage.Recommendations)) },
                onBrowser = { openFromSidebar(AppRoute.Browser) },
                onTeach = { app.teach.prefill(""); openFromSidebar(AppRoute.Teach) },
                onCalls = { openFromSidebar(AppRoute.Calls()) },
                onConnectAi = { openFromSidebar(AppRoute.Settings(SettingsPage.ComputerAccess)) },
                onChannels = { openFromSidebar(AppRoute.Settings(SettingsPage.MessagingChannels)) },
                frames = if (nav.current == AppRoute.Chat) app.taskState.frames else null,
                operationRun = app.taskState::run,
                chatActive = nav.current == AppRoute.Chat,
                content = { openDrawer ->
                    openDrawerAction[0] = openDrawer
                    movablePage(page)
                },
            ) }
        } else {
            openDrawerAction[0] = {}
            movablePage(page)
        }
        if (updateSheet) updateState.update?.let { release ->
            UpdateSheet(release, BuildConfig.VERSION_NAME, BuildConfig.BETA,
                onOpenUrl = { openInBrowser(context, it) }, onDismiss = { updateSheet = false })
        }
    }
    }
    }

    VoiceCallHost(voiceCall, voiceCallSignal + localVoiceCall, showPage = { nav.bringToTop(AppRoute.VoiceCall) }, hidePage = { nav.leave(AppRoute.VoiceCall) }, onGoConfigure = { gate ->
        nav.push(if (gate == com.shlok.ezer.voicecall.ui.VoiceCallGateStage.NeedListenSpeak) AppRoute.CallMode else AppRoute.Calls())
    })

    val restored by BackupRestoreGate.restored.collectAsStateWithLifecycle()
    restored?.let { manifest ->
        BackupRestoredDialog(manifest, onCloseApp = { com.shlok.ezer.EzerRestart.closeForRestore(context) })
    }
    if (starPrompt) StarPromptDialog(
        onGoGitHub = {
            starPrompt = false
            starAwaitingReturn = true
            openGitHub(context, EzerLinks.REPO)
        },
        onStarred = { StarPromptState(context).markStarred(); starPrompt = false },
        onDismiss = { starPrompt = false },
    )
}
