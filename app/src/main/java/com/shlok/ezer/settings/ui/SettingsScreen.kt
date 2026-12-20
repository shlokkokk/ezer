package com.shlok.ezer.settings.ui

import com.shlok.ezer.cap.phone.setup.PhoneSetupCopy
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.shlok.ezer.core.agent.SpeedFlags
import com.shlok.ezer.ui.components.focusHighlightTarget
import com.shlok.ezer.telegram.ui.TelegramEntryStatus
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.shlok.ezer.ui.components.ValueTone
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.shlok.ezer.BuildConfig
import com.shlok.ezer.R
import com.shlok.ezer.cap.phone.a11y.ScreenAccessibility
import com.shlok.ezer.cap.sandbox.SandboxState
import com.shlok.ezer.cap.web.WebProxy
import com.shlok.ezer.capsule.CapsuleMode
import com.shlok.ezer.capsule.CapsuleSetup
import com.shlok.ezer.core.cap.sandbox.SandboxStatus
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.i18n.trPlural
import com.shlok.ezer.settings.AccessibilityState
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.settings.NetProxyStore
import com.shlok.ezer.settings.Prerequisites
import com.shlok.ezer.settings.Problem
import com.shlok.ezer.settings.ProviderConnection
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.SystemStatus
import com.shlok.ezer.settings.WebSearchConfig
import com.shlok.ezer.settings.WebSearchSettings
import com.shlok.ezer.settings.configFor
import com.shlok.ezer.settings.setVisionGroundingVerified
import com.shlok.ezer.ui.NavSlide
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.FocusTargetHost
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.LocalFocusTarget
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.PageScrolls
import com.shlok.ezer.ui.components.PillTone
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.StateCard
import com.shlok.ezer.ui.components.StatusPill
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.channel.ChannelConnectionState
import com.shlok.ezer.telegram.ui.TelegramSettingsScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.shlok.ezer.about.ui.AboutCopy
import com.shlok.ezer.about.ui.TrailingValue
import com.shlok.ezer.backup.ui.BackupScreen
import com.shlok.ezer.calls.ui.CallSettingsScreen
import com.shlok.ezer.capsule.ui.CapsuleEntriesScreen
import com.shlok.ezer.capsule.ui.CapsuleScreen
import com.shlok.ezer.capsule.ui.CapsuleSettingsCopy
import com.shlok.ezer.files.ui.DeviceDirectoriesScreen
import com.shlok.ezer.mcp.ui.McpScreen
import com.shlok.ezer.mcp.ui.McpServersScreen
import com.shlok.ezer.memory.ui.Link
import com.shlok.ezer.plugin.ui.PluginsScreen
import com.shlok.ezer.selfcheck.ui.SelfCheckScreen
import com.shlok.ezer.settings.ui.models.edit
import com.shlok.ezer.settings.ui.models.refresh
import com.shlok.ezer.task.ui.RecommendedTasksScreen
import com.shlok.ezer.task.ui.RunStatsScreen
import com.shlok.ezer.ui.openInBrowser
import com.shlok.ezer.memory.MemoryRuntime
import com.shlok.ezer.memory.ui.MemorySummary
import com.shlok.ezer.memory.ui.rememberMemorySummary

private const val SHIZUKU_SETUP_GUIDE_URL = "https://shizuku.rikka.app/guide/setup/"

@Composable
fun SettingsScreen(
    store: ProviderStore,
    status: SystemStatus,
    androidRelease: String,
    onFix: (Fix) -> Unit,
    onBack: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenMemory: (() -> Unit)? = null,
    onOpenSkills: (() -> Unit)? = null,
    onOpenFiles: () -> Unit = {},
    onOpenPlans: () -> Unit = {},
    
    onOpenMiniApps: () -> Unit = {},
    
    updateVersion: String? = null,
    onOpenAbout: () -> Unit = {},
    
    onUseSavedTask: (String) -> Unit = {},
    
    onOpenConversation: ((String) -> Unit)? = null,
    
    mcpServers: com.shlok.ezer.settings.McpServerStore? = null,
    
    onOpenPersonas: (() -> Unit)? = null,
    
    openPage: SettingsPage? = null,
    
    openFocus: String? = null,
    onPageOpened: () -> Unit = {},
    
    onOpenModelRoute: ((SettingsModelRoute) -> Unit)? = null,
    
    navigator: SettingsNavigator? = null,
    slots: SettingsSlots = SettingsSlots(),
) {
    val effectiveNavigator = navigator ?: remember(
        onOpenModels, onOpenMemory, onOpenSkills, onOpenFiles, onOpenPlans,
        onOpenMiniApps, onOpenAbout, onOpenPersonas, onOpenConversation, onOpenModelRoute,
    ) {
        SettingsNavigator { route ->
            when (route) {
                SettingsRoute.Models -> onOpenModels()
                SettingsRoute.Memory -> onOpenMemory?.invoke()
                SettingsRoute.Skills -> onOpenSkills?.invoke()
                SettingsRoute.Files -> onOpenFiles()
                SettingsRoute.Plans -> onOpenPlans()
                SettingsRoute.MiniApps -> onOpenMiniApps()
                SettingsRoute.About -> onOpenAbout()
                SettingsRoute.Personas -> onOpenPersonas?.invoke()
                SettingsRoute.Voice -> onOpenModels()
                SettingsRoute.Calls -> onOpenModels()
                SettingsRoute.Capsule -> {}
                is SettingsRoute.Conversation -> onOpenConversation?.invoke(route.conversationId)
                is SettingsRoute.ModelRoute -> onOpenModelRoute?.invoke(route.route)
            }
        }
    }
    val configs by store.configs.collectAsState()
    val roles by store.roles.collectAsState()
    val groups by store.groups.collectAsState()
    val visionConfig = remember(configs, roles) { store.configFor(ModelRole.Vision) }
    var page by rememberSaveable { mutableStateOf(openPage ?: SettingsPage.Home) }
    var entry by rememberSaveable { mutableStateOf(openPage) }
    var jumpFrom by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    var jumpTo by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    fun setJump(v: SettingsJump?) { jumpFrom = v?.from; jumpTo = v?.to }
    val pageScrolls = rememberSaveable(saver = PageScrolls.Saver) { PageScrolls() }
    val focusHost = remember { FocusTargetHost() }
    var explaining by remember { mutableStateOf<Problem?>(null) }

    LaunchedEffect(openPage) {
        if (openPage != null) {
            focusHost.clear()
            openFocus?.let(focusHost::request)
            page = openPage
            entry = openPage
            onPageOpened()
        }
    }

    fun fix(f: Fix) = when (f) {
        Fix.AddModel -> effectiveNavigator.open(SettingsRoute.Models)
        Fix.OpenPhoneHelper -> { focusHost.request(SettingsFocusKey.SHIZUKU); page = SettingsPage.PhoneOps }
        else -> onFix(f)
    }
    val onProblem: (Problem) -> Unit = { p -> StatusCopy.directFix(p)?.let(::fix) ?: run { explaining = p } }
    fun openPermission(from: SettingsPage, key: String) {
        setJump(SettingsJump(from, SettingsPage.Permissions))
        focusHost.request(key)
        page = SettingsPage.Permissions
    }

    val context = LocalContext.current
    val recommendedTasks = remember { (context.applicationContext as com.shlok.ezer.EzerApp).recommendedTasks }
    val shellManager = remember { com.shlok.ezer.cap.phone.PhoneServices.of(context).shellManager }
    val root = remember { shellManager.root }
    val rootState by root.state.collectAsState()
    LaunchedEffect(Unit) { root.refresh() }
    val telegram = remember { (context.applicationContext as com.shlok.ezer.EzerApp).telegram }
    val telegramState by telegram.state.collectAsState()
    val discord = remember { (context.applicationContext as com.shlok.ezer.EzerApp).discord }
    val slack = remember { (context.applicationContext as com.shlok.ezer.EzerApp).slack }
    val flags = remember { FeatureFlags.get(context) }
    val capsulePrefs = remember { com.shlok.ezer.capsule.CapsulePrefs.get(context) }
    var splashSkip by remember { mutableStateOf(flags.splashSkip()) }
    var operatingPace by remember { mutableStateOf(flags.operatingPace()) }
    val capsuleMode by remember(capsulePrefs) { capsulePrefs.capsuleModeChanges() }.collectAsState(capsulePrefs.capsuleMode())
    var capsuleIdleOpacity by remember { mutableStateOf(capsulePrefs.capsuleIdleOpacity()) }
    var capsuleCardScale by remember { mutableStateOf(capsulePrefs.capsuleCardScale()) }
    val language = remember { AppLanguage.current(context) }
    var speed by remember { mutableStateOf(flags.speedFlags()) }
    val scope = rememberCoroutineScope()
    val sandboxStatus by remember { SandboxState.get(context) }.status.collectAsState()
    val proxies = remember { NetProxyStore.get(context) }
    var proxy by remember { mutableStateOf<String?>(null) }
    var browserProxy by remember { mutableStateOf<WebProxy.Mode?>(null) }
    var editingProxy by remember { mutableStateOf(false) }
    LaunchedEffect(proxy) {
        if (proxy == null) proxy = withContext(Dispatchers.IO) { proxies.get() }
        browserProxy = withContext(Dispatchers.IO) { WebProxy.mode() }
    }
    val searchSettings = remember { WebSearchSettings.get(context) }
    var webSearch by remember { mutableStateOf<WebSearchConfig?>(null) }
    LaunchedEffect(Unit) { webSearch = withContext(Dispatchers.IO) { searchSettings.get() } }
    val searchWrites = remember { Dispatchers.IO.limitedParallelism(1) }
    val deviceDirectories = remember { com.shlok.ezer.settings.DeviceDirectoryStore.get(context) }
    val envVars = remember { com.shlok.ezer.settings.EnvVarStore.get(context) }
    val mcp = remember { (context.applicationContext as com.shlok.ezer.EzerApp).mcp }
    val mcpServerList = mcpServers?.servers?.collectAsState()?.value
    val mcpNetworkOn by mcp.settings.enabled.collectAsState()
    val mcpUsbOn by mcp.usb.enabled.collectAsState()
    val relayConfig by mcp.relaySettings.config.collectAsState()
    val tailscaleConfig by mcp.tailscaleSettings.config.collectAsState()
    val mcpOn = mcpNetworkOn || mcpUsbOn || remember(relayConfig, tailscaleConfig) { mcp.remoteOn }
    val mcpClients by mcp.oauth.clients.collectAsState()
    val mcpTokenClients by mcp.tokenClients.clients.collectAsState()
    val pluginRegistry = remember { (context.applicationContext as com.shlok.ezer.EzerApp).plugins }
    val pluginRecords by pluginRegistry.plugins.collectAsState()
    val showDeveloper = com.shlok.ezer.record.DetailedTraces.supportedBuild
    val back: () -> Unit = {
        focusHost.clear()
        val from = page
        val jump = jumpFrom?.let { f -> jumpTo?.let { t -> SettingsJump(f, t) } }
        when (val to = page.backTo(entry, jump)) {
            null -> { entry = null; onBack() }
            else -> page = to
        }
        if (jump?.to == from) setJump(null)
    }

    if (page != SettingsPage.Home) BackHandler { back() }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    val searchAvailable = buildSet {
        if (status.sdkInt >= Prerequisites.MIN_SDK) add(SettingsRequirement.Recovery)
        if (sandboxStatus !is SandboxStatus.Unsupported) add(SettingsRequirement.Sandbox)
        if (mcpServers != null) add(SettingsRequirement.McpServers)
        if (rootState.suPresent) add(SettingsRequirement.Root)
        if (showDeveloper) add(SettingsRequirement.Developer)
        if (onOpenPersonas != null) add(SettingsRequirement.Personas)
        if (onOpenMemory != null) add(SettingsRequirement.Memory)
        if (onOpenModelRoute != null) add(SettingsRequirement.ModelSubPages)
    }
    val openSearchResult: (SettingsDestination) -> Unit = { d ->
        focusHost.clear()
        when (d) {
            is SettingsDestination.Page -> {
                d.item?.let(focusHost::request)
                if (d.page == SettingsPage.Home) {
                    searchQuery = ""
                } else {
                    page = d.page
                }
            }
            SettingsDestination.Models -> effectiveNavigator.open(SettingsRoute.Models)
            is SettingsDestination.ModelRoute -> effectiveNavigator.open(SettingsRoute.ModelRoute(d.route))
            SettingsDestination.Plans -> effectiveNavigator.open(SettingsRoute.Plans)
            SettingsDestination.Files -> effectiveNavigator.open(SettingsRoute.Files)
            SettingsDestination.MiniApps -> effectiveNavigator.open(SettingsRoute.MiniApps)
            SettingsDestination.Personas -> effectiveNavigator.open(SettingsRoute.Personas)
            SettingsDestination.Memory -> effectiveNavigator.open(SettingsRoute.Memory)
            SettingsDestination.Skills -> effectiveNavigator.open(SettingsRoute.Skills)
            SettingsDestination.Proxy -> editingProxy = true
            SettingsDestination.About -> effectiveNavigator.open(SettingsRoute.About)
        }
    }

    val visiblePage = when {
        !showDeveloper && (page == SettingsPage.Developer || page == SettingsPage.RunStats || page == SettingsPage.ProactiveDiag) -> SettingsPage.Home
        page == SettingsPage.Root && !rootState.suPresent -> SettingsPage.Advanced
        else -> page
    }
    CompositionLocalProvider(LocalFocusTarget provides focusHost) {
    NavSlide(visiblePage, depth = { it.depth() }) { currentPage ->
    when (currentPage) {
        SettingsPage.Home -> SettingsContent(
            status = status, androidRelease = androidRelease,
            mainModel = roles.main?.let { id -> configs.firstOrNull { it.id == id } }?.let(ProviderConnection::displayName)
                ?: roles.mainGroup?.let { id -> groups.firstOrNull { it.id == id }?.name },
            onBack = onBack, onProblem = onProblem, onOpenModels = { effectiveNavigator.open(SettingsRoute.Models) },
            onOpenPhoneOps = { page = SettingsPage.PhoneOps },
            permissions = permissionsSummary(status), onOpenPermissions = { page = SettingsPage.Permissions },
            onOpenMessagingChannels = { page = SettingsPage.MessagingChannels },
            telegramState = telegramState,
            discord = discord,
            slack = slack,
            onOpenProactive = { page = SettingsPage.Proactive },
            readNotices = remember { (context.applicationContext as com.shlok.ezer.EzerApp).proactive.enabled }.collectAsState().value,
            computerAccess = mcpOn, connectedAis = mcpClients.size + mcpTokenClients.size, onOpenComputerAccess = { page = SettingsPage.ComputerAccess },
            mcpServersCount = mcpServerList?.size, onOpenMcpServers = { page = SettingsPage.McpServers },
            memorySummary = rememberMemorySummary(remember { MemoryRuntime.of(context) }).value,
            onOpenMemory = onOpenMemory?.let { { effectiveNavigator.open(SettingsRoute.Memory) } },
            onOpenSkills = onOpenSkills?.let { { effectiveNavigator.open(SettingsRoute.Skills) } },
            capsuleMode = capsuleMode, onOpenCapsule = { page = SettingsPage.Capsule },
            language = language, onOpenLanguage = { page = SettingsPage.Language },
            onOpenBackup = { page = SettingsPage.Backup },
            onOpenPersonas = onOpenPersonas?.let { { effectiveNavigator.open(SettingsRoute.Personas) } },
            onOpenAdvanced = { page = SettingsPage.Advanced },
            versionName = BuildConfig.VERSION_NAME, updateVersion = updateVersion, onOpenAbout = { effectiveNavigator.open(SettingsRoute.About) },
            searchQuery = searchQuery, onSearchQuery = { searchQuery = it },
            searchAvailable = searchAvailable, onOpenSearchResult = openSearchResult,
            scrollState = pageScrolls.of(SettingsPage.Home),
        )
        SettingsPage.Advanced -> AdvancedSettingsContent(
            proxy = proxy, proxyNote = proxy?.let { NetProxyCopy.subtitle(it, browserProxy) }, onOpenProxy = { editingProxy = true },
            sandbox = sandboxStatus, onOpenSandbox = { page = SettingsPage.Sandbox },
            pluginsCount = pluginRecords.size, onOpenPlugins = { page = SettingsPage.Plugins },
            showRoot = rootState.suPresent, rootCommands = rootState.commands, onOpenRoot = { page = SettingsPage.Root },
            showDeveloper = showDeveloper, onOpenDeveloper = { page = SettingsPage.Developer },
            onBack = back,
            scrollState = pageScrolls.of(SettingsPage.Advanced),
        )
        SettingsPage.AppAccess -> AppAccessScreen(onBack = back)
        SettingsPage.MessagingChannels -> MessagingChannelsScreen(
            telegramState = telegramState,
            telegramBound = telegram.store.account() != null,
            onOpenTelegram = { page = SettingsPage.Telegram },
            discord = discord,
            onOpenDiscord = { page = SettingsPage.Discord },
            slack = slack,
            onOpenSlack = { page = SettingsPage.Slack },
            onBack = back,
            scrollState = pageScrolls.of(SettingsPage.MessagingChannels),
        )
        SettingsPage.Telegram -> TelegramSettingsScreen(telegram, onBack = back)
        SettingsPage.Discord -> com.shlok.ezer.discord.ui.DiscordSettingsScreen(discord, onBack = back)
        SettingsPage.Slack -> com.shlok.ezer.slack.ui.SlackSettingsScreen(slack, onBack = back)
        SettingsPage.PhoneOps -> {
            LaunchedEffect(Unit) { shellManager.usbScript.refresh() }
            var folderRoots by remember { mutableStateOf<List<String>>(emptyList()) }
            LaunchedEffect(Unit) {
                folderRoots = withContext(Dispatchers.IO) {
                    val roots = com.shlok.ezer.cap.sandbox.GrantedFolderFiles(context, deviceDirectories).roots()
                    buildList {
                        addAll(roots.keys)
                        if (deviceDirectories.download().enabled) add(com.shlok.ezer.core.cap.sandbox.FolderFiles.DOWNLOAD)
                    }
                }
            }
            val usbCommand = remember { shellManager.usbScript.command() }
            PhoneOpsScreen(
                status, androidRelease, onProblem, onBack = back,
                onRefreshShizuku = { shellManager.refreshShizukuAsync() },
                onRepair = { onFix(Fix.RepairPhoneHelper) },
                rootPresent = rootState.suPresent,
                usbCommand = usbCommand,
                onCopyUsbCommand = {
                    context.getSystemService(android.content.ClipboardManager::class.java)
                        .setPrimaryClip(android.content.ClipData.newPlainText(PhoneSetupCopy.USB_TITLE, usbCommand))
                    android.widget.Toast.makeText(context, PhoneSetupCopy.USB_COPIED, android.widget.Toast.LENGTH_SHORT).show()
                },
                onGrantShizuku = {
                    if (!shellManager.shizuku.openGrantPermissionOrApp(context)) {
                        openInBrowser(context, SHIZUKU_SETUP_GUIDE_URL)
                    }
                },
                onOpenShizukuGuide = { openInBrowser(context, SHIZUKU_SETUP_GUIDE_URL) },
                onOpenRoot = { setJump(SettingsJump(SettingsPage.PhoneOps, SettingsPage.Root)); page = SettingsPage.Root },
                splashSkip = splashSkip,
                onSplashSkip = { flags.setSplashSkip(it); splashSkip = it },
                folders = folderRoots,
                onOpenFolders = { page = SettingsPage.DeviceDirectories },
                onOpenSelfCheck = { page = SettingsPage.SelfCheck },
                blockedApps = remember { (context.applicationContext as com.shlok.ezer.EzerApp).appAccess.state }.collectAsState().value.blocked.size,
                onOpenAppAccess = { page = SettingsPage.AppAccess },
                operatingPace = operatingPace, onOpenPace = { page = SettingsPage.AppPace },
                pocketAvailable = remember { com.shlok.ezer.pocket.PocketGuardManager.sensorsAvailable(context) },
                screenOff = {
                    slots.screenOff?.invoke { openPermission(SettingsPage.PhoneOps, it) }
                },
                scrollState = pageScrolls.of(SettingsPage.PhoneOps),
            )
        }
        SettingsPage.Permissions -> PermissionsScreen(status, onBack = back, scrollState = pageScrolls.of(SettingsPage.Permissions), onFix = ::fix)
        SettingsPage.AppPace -> AppPaceScreen(operatingPace, onGlobal = { flags.setOperatingPace(it); operatingPace = it }, flags, onBack = back)
        SettingsPage.Language -> LanguageScreen(language, onLanguage = { AppLanguage.set(context, it) }, onBack = back)
        SettingsPage.Recommendations -> RecommendedTasksScreen(recommendedTasks, onBack = back, onUse = onUseSavedTask)
        SettingsPage.Capsule -> CapsuleScreen(
            capsuleMode, onMode = {
                capsulePrefs.setCapsuleMode(it)
                if (CapsuleSetup.needsAccessibility(it, ScreenAccessibility.instance.value != null)) onFix(Fix.OpenAccessibility)
            }, onBack = back,
            idleOpacity = capsuleIdleOpacity,
            onIdleOpacity = { capsulePrefs.setCapsuleIdleOpacity(it); capsuleIdleOpacity = it },
            cardScale = capsuleCardScale,
            onCardScale = { capsulePrefs.setCapsuleCardScale(it); capsuleCardScale = it },
            onOpenEntries = { page = SettingsPage.CapsuleEntries },
        )
        SettingsPage.CapsuleEntries -> CapsuleEntriesScreen(onBack = back)
        SettingsPage.Plugins -> PluginsScreen(
            pluginRegistry, onBack = back,
            envVarCount = envVars.changes.collectAsState(envVars.all()).value.size,
            onOpenEnvVars = { page = SettingsPage.EnvVars },
        )
        SettingsPage.EnvVars -> EnvVarSettingsScreen(envVars, onBack = back)
        SettingsPage.WebSearch -> webSearch?.let { initial ->
            WebSearchScreen(
                initial,
                onSave = { config ->
                    webSearch = config
                    scope.launch(searchWrites) { searchSettings.set(config) }
                },
                onBack = back,
            )
        }
        SettingsPage.Sandbox -> SandboxScreen(onBack = back)
        SettingsPage.SelfCheck -> SelfCheckScreen(status, onBack = back)
        SettingsPage.ComputerAccess -> McpScreen(
            mcp,
            onBack = back,
            onOpenConversation = onOpenConversation?.let { { id -> effectiveNavigator.open(SettingsRoute.Conversation(id)) } },
        )
        SettingsPage.McpServers -> mcpServers?.let { McpServersScreen(it, onBack = back) }
        SettingsPage.Root -> RootScreen(helperRow = status.sdkInt >= Prerequisites.MIN_SDK, onBack = back)
        SettingsPage.Developer -> DeveloperOptionsScreen(
            speed, onSpeed = { flags.setSpeed(it); speed = it }, onBack = back,
            grounding = visionConfig?.let { GroundingSetting(it.model, it.capabilities.groundingVerified) },
            onGrounding = { verified -> scope.launch { withContext(Dispatchers.IO) { store.setVisionGroundingVerified(verified) } } },
            onOpenRunStats = { page = SettingsPage.RunStats },
            onOpenProactiveDiag = { page = SettingsPage.ProactiveDiag },
            onMiniAppSelfTest = {
                val miniApps = com.shlok.ezer.miniapp.MiniApps.get(context)
                val fails = withContext(Dispatchers.IO) { miniApps.selfTest() } + miniApps.probeSelfTest()
                android.util.Log.i("MiniApps", "self-test: ${if (fails.isEmpty()) "passed" else fails.joinToString(" | ")}")
                fails
            },
            scrollState = pageScrolls.of(SettingsPage.Developer),
        )
        SettingsPage.DeviceDirectories -> DeviceDirectoriesScreen(
            deviceDirectories,
            remember { com.shlok.ezer.cap.phone.PhoneServices.of(context).hub },
            onBack = back,
        )
        SettingsPage.RunStats -> RunStatsScreen(remember { (context.applicationContext as com.shlok.ezer.EzerApp).runRecords.metrics }, onBack = back)
        SettingsPage.Proactive -> com.shlok.ezer.proactive.ProactiveScreen(onBack = back,
            onOpenPermission = { openPermission(SettingsPage.Proactive, it) })
        SettingsPage.ProactiveDiag -> com.shlok.ezer.proactive.ui.ProactiveDiagScreen(onBack = back)
        SettingsPage.Backup -> BackupScreen(onBack = back)
    }
    }
    }

    if (editingProxy) NetProxyDialog(
        initial = proxy.orEmpty(),
        onDismiss = { editingProxy = false },
        onSave = { v ->
            scope.launch {
                withContext(Dispatchers.IO) { proxies.set(v) }
                proxy = v.trim()
                editingProxy = false
            }
        },
    )

    explaining?.let { p ->
        val e = StatusCopy.explain(p, androidRelease)
        EzerDialog(
            onDismissRequest = { explaining = null },
            title = { Text(e.title) },
            text = {
                Column {
                    Text(e.body)
                    e.secondaryAction?.let { (label, destination) ->
                        TextButton(onClick = {
                            explaining = null
                            fix(destination)
                        }) { Text(label) }
                    }
                }
            },
            confirmButton = {
                if (e.action != null && e.fix != null) {
                    TextButton({ explaining = null; fix(e.fix) }) { Text(e.action) }
                } else {
                    TextButton({ explaining = null }) { Text(stringResource(R.string.ok_got_it)) }
                }
            },
            dismissButton = if (e.fix != null) ({ TextButton({ explaining = null }) { Text(stringResource(R.string.cancel)) } }) else null,
        )
    }

}

@Composable
internal fun SettingsContent(
    status: SystemStatus,
    androidRelease: String,
    
    mainModel: String?,
    onBack: () -> Unit,
    onProblem: (Problem) -> Unit,
    onOpenModels: () -> Unit,
    onOpenPhoneOps: () -> Unit = {},
    
    permissions: Pair<String, ValueTone>? = null,
    onOpenPermissions: () -> Unit = {},
    onOpenMessagingChannels: () -> Unit = {},
    telegramState: ChannelConnectionState = ChannelConnectionState.NeedsBinding,
    discord: com.shlok.ezer.discord.DiscordRuntime? = null,
    slack: com.shlok.ezer.slack.SlackRuntime? = null,
    
    onOpenProactive: () -> Unit = {},
    readNotices: Boolean = false,
    
    
    computerAccess: Boolean? = null,
    
    connectedAis: Int = 0,
    onOpenComputerAccess: () -> Unit = {},
    
    mcpServersCount: Int? = null,
    onOpenMcpServers: () -> Unit = {},
    
    memorySummary: MemorySummary? = null,
    
    onOpenMemory: (() -> Unit)? = null,
    onOpenSkills: (() -> Unit)? = null,
    
    capsuleMode: CapsuleMode = CapsuleMode.DEFAULT,
    onOpenCapsule: () -> Unit = {},
    
    language: AppLanguage = AppLanguage.System,
    onOpenLanguage: () -> Unit = {},
    onOpenBackup: (() -> Unit)? = null,
    onOpenPersonas: (() -> Unit)? = null,
    onOpenAdvanced: () -> Unit = {},
    
    versionName: String = "",
    updateVersion: String? = null,
    onOpenAbout: () -> Unit = {},
    
    
    searchQuery: String = "",
    onSearchQuery: (String) -> Unit = {},
    
    searchAvailable: Set<SettingsRequirement> = emptySet(),
    onOpenSearchResult: (SettingsDestination) -> Unit = {},
    
    scrollState: ScrollState = rememberScrollState(),
) {
    val check = Prerequisites.check(status, hasMainModel = mainModel != null)
    if (searchQuery.isNotEmpty()) BackHandler { onSearchQuery("") }
    PageScaffold(stringResource(R.string.settings_title), onBack, scrollState = scrollState, viewportModifier = Modifier.imePadding()) {
        SettingsSearchBar(searchQuery, onSearchQuery)
        Spacer(Modifier.height(12.dp))
        if (searchQuery.isNotBlank()) {
            SettingsSearchResults(searchQuery, remember(searchAvailable) { SettingsSearchIndex.available(searchAvailable) }, onOpenSearchResult)
            return@PageScaffold
        }

        StatusSummary(check, onProblem)

        GroupCard {
            ListRow(EzerIcons.Spark, stringResource(R.string.settings_model), first = true, onClick = onOpenModels) {
                RowValue(mainModel ?: stringResource(R.string.settings_not_set))
                RowChevron()
            }
        }

        CardGap()
        GroupCard {
            ListRow(EzerIcons.Phone, stringResource(R.string.settings_phone_ops), first = true, onClick = onOpenPhoneOps) {
                PhoneOpsPill(status)
                RowChevron()
            }
            permissions?.let { (value, tone) ->
                ListRow(EzerIcons.Shield, stringResource(R.string.settings_permissions), onClick = onOpenPermissions, modifier = Modifier.testTag("settings-permissions")) {
                    RowValue(value, tone); RowChevron()
                }
            }
            ListRow(EzerIcons.Ripple, stringResource(R.string.proactive_title), onClick = onOpenProactive) {
                RowValue(stringResource(if (readNotices) R.string.state_on else R.string.state_off)); RowChevron()
            }
            mcpServersCount?.let { count ->
                ListRow(EzerIcons.Link, stringResource(R.string.mcp_servers_title), onClick = onOpenMcpServers) {
                    RowValue(stringResource(R.string.mcp_servers_count, count)); RowChevron()
                }
            }
            onOpenSkills?.let { open ->
                ListRow(EzerIcons.Wrench, stringResource(R.string.memory_skills), onClick = open, modifier = Modifier.testTag("settings-skills")) {
                    memorySummary?.let { s -> RowValue(pluralStringResource(R.plurals.settings_skills_count, s.skills, s.skills)) }
                    RowChevron()
                }
            }
        }

        CardGap()
        GroupCard {
            ListRow(EzerIcons.Chats, stringResource(R.string.messaging_channels_title), first = true, onClick = onOpenMessagingChannels) {
                MessagingChannelsSummary(telegramState, discord, slack)
                RowChevron()
            }
            computerAccess?.let { on ->
                ListRow(EzerIcons.Link, stringResource(R.string.mcp_title), onClick = onOpenComputerAccess) {
                    RowValue(if (on && connectedAis > 0) stringResource(R.string.connect_ais_in_use, connectedAis)
                        else stringResource(if (on) R.string.state_on else R.string.state_off))
                    RowChevron()
                }
            }
        }

        if (onOpenPersonas != null || onOpenMemory != null) {
        CardGap()
        GroupCard {
            onOpenPersonas?.let { open ->
                val personas = (LocalContext.current.applicationContext as? com.shlok.ezer.EzerApp)?.personas
                ListRow(EzerIcons.Person, stringResource(R.string.persona_title), first = true, onClick = open) {
                    if (personas != null) RowValue(personaSummaryValue(personas))
                    RowChevron()
                }
            }
            onOpenMemory?.let { open ->
                ListRow(
                    EzerIcons.Book, stringResource(R.string.memory_memory), first = onOpenPersonas == null, onClick = open,
                    modifier = Modifier.testTag("settings-memory"),
                ) {
                    memorySummary?.let { RowValue(pluralStringResource(R.plurals.settings_memory_count, it.memories, it.memories)) }
                    RowChevron()
                }
            }
        }
        }

        CardGap()
        GroupCard {
            ListRow(EzerIcons.Ring, CapsuleSettingsCopy.TITLE, first = true, onClick = onOpenCapsule) {
                RowValue(if (capsuleMode == CapsuleMode.Off) stringResource(R.string.state_turned_off) else CapsuleSettingsCopy.label(capsuleMode))
                RowChevron()
            }
            ListRow(EzerIcons.Globe, stringResource(R.string.settings_language_appearance), onClick = onOpenLanguage) {
                RowValue(languageLabel(language))
                RowChevron()
            }
        }

        CardGap()
        GroupCard {
            onOpenBackup?.let {
                ListRow(EzerIcons.Data, stringResource(R.string.backup_title), first = true, onClick = it) { RowChevron() }
            }
            ListRow(EzerIcons.Sliders, stringResource(R.string.settings_advanced), first = onOpenBackup == null, onClick = onOpenAdvanced) { RowChevron() }
        }

        CardGap()
        GroupCard {
            ListRow(EzerIcons.Info, stringResource(R.string.settings_about), first = true, onClick = onOpenAbout) {
                TrailingValue(AboutCopy.settingsValue(updateVersion, versionName))
                RowChevron()
            }
        }
    }
}

@Composable
private fun CardGap() = Spacer(Modifier.height(12.dp))

@Composable
fun AdvancedSettingsContent(
    onBack: () -> Unit,
    proxy: String? = null,
    proxyNote: String? = null,
    onOpenProxy: () -> Unit = {},
    sandbox: SandboxStatus? = null,
    onOpenSandbox: () -> Unit = {},
    pluginsCount: Int? = null,
    onOpenPlugins: () -> Unit = {},
    showRoot: Boolean = false,
    rootCommands: Boolean = false,
    onOpenRoot: () -> Unit = {},
    showDeveloper: Boolean = false,
    onOpenDeveloper: () -> Unit = {},
    scrollState: ScrollState = rememberScrollState(),
) {
    PageScaffold(stringResource(R.string.settings_advanced), onBack, scrollState = scrollState) {
        val sandboxRow = sandbox?.takeIf { it !is SandboxStatus.Unsupported }
        if (pluginsCount != null || sandboxRow != null || showRoot) {
            GroupLabel(stringResource(R.string.settings_extensions))
            GroupCard {
                var first = true
                fun take(): Boolean = first.also { first = false }
                pluginsCount?.let {
                    ListRow(EzerIcons.Cube, stringResource(R.string.plugins_title), first = take(), onClick = onOpenPlugins) {
                        RowValue(trPlural(R.plurals.plugins_count, it)); RowChevron()
                    }
                }
                if (sandboxRow != null) {
                    ListRow(EzerIcons.Terminal, stringResource(R.string.settings_sandbox), stringResource(R.string.settings_sandbox_sub), first = take(), onClick = onOpenSandbox) {
                        RowValue(sandboxValue(sandboxRow)); RowChevron()
                    }
                }
                if (showRoot) {
                    ListRow(EzerIcons.Key, PhoneSetupCopy.ROOT_GROUP, PhoneSetupCopy.rootEntryLine(rootCommands), first = take(), onClick = onOpenRoot) {
                        RowChevron()
                    }
                }
            }
        }
        GroupLabel(stringResource(R.string.settings_advanced_other))
        GroupCard {
            var first = true
            fun take(): Boolean = first.also { first = false }
            proxy?.let {
                ListRow(EzerIcons.Cloud, NetProxyCopy.TITLE, proxyNote, first = take(), onClick = onOpenProxy) {
                    RowValue(NetProxyCopy.value(it)); RowChevron()
                }
            }
            if (showDeveloper) {
                ListRow(EzerIcons.Code, stringResource(R.string.settings_developer), first = take(), onClick = onOpenDeveloper) { RowChevron() }
            }
        }
    }
}

@Composable
private fun PhoneOpsPill(status: SystemStatus) {
    when {
        status.sdkInt < Prerequisites.MIN_SDK -> StatusPill(stringResource(R.string.pill_unsupported), PillTone.Neutral)
        status.builtinShell == BuiltinShellStatus.Running && status.accessibility == AccessibilityState.On -> StatusPill(stringResource(R.string.pill_available), PillTone.Ok)
        else -> StatusPill(stringResource(R.string.pill_needs_attention), PillTone.Warn)
    }
}

private fun sandboxValue(s: SandboxStatus): String = when (s) {
    is SandboxStatus.Ready -> tr(R.string.sandbox_ready)
    is SandboxStatus.Installing -> tr(R.string.sandbox_preparing)
    is SandboxStatus.Broken -> tr(R.string.pill_needs_attention)
    else -> tr(R.string.sandbox_not_prepared)
}

@Composable
private fun StatusSummary(check: Prerequisites.Check, onProblem: (Problem) -> Unit) {
    val problem = check.headline
    if (problem != null) {
        val copy = StatusCopy.banner(problem)
        StateCard(
            EzerIcons.Exclaim, copy.title, copy.detail,
            if (problem in check.blockers) TileTone.Bad else TileTone.Warn,
            Modifier.testTag("settings-status"),
        ) {
            EzerButton(copy.link, { onProblem(problem) }, kind = ButtonKind.Tonal, size = ButtonSize.Small)
        }
    }
}

internal fun notificationsFix(status: SystemStatus): Fix = when {
    !status.notificationsAllowed -> Fix.AllowNotifications
    status.attentionLowered -> Fix.OpenAttentionChannel
    status.resultLowered -> Fix.OpenResultChannel
    else -> Fix.AllowNotifications
}
