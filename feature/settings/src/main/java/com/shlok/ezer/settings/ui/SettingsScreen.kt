package com.shlok.ezer.settings.ui

import com.shlok.ezer.contracts.SettingsFocusKey
import com.shlok.ezer.cap.phone.setup.PhoneSetupCopy
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.shlok.ezer.core.agent.SpeedFlags
import com.shlok.ezer.ui.components.focusHighlightTarget
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.testTag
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.testTag
import com.shlok.ezer.cap.phone.a11y.ScreenAccessibility
import com.shlok.ezer.cap.sandbox.SandboxState
import com.shlok.ezer.cap.web.WebProxy
import com.shlok.ezer.core.cap.sandbox.SandboxStatus
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.contracts.AccessibilityState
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
import com.shlok.ezer.ui.components.ValueTone
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.shlok.ezer.settings.ui.models.edit
import com.shlok.ezer.settings.ui.models.refresh
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.device
import com.shlok.ezer.strings.settings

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
    val configs by store.configs.collectAsStateWithLifecycle()
    val roles by store.roles.collectAsStateWithLifecycle()
    val groups by store.groups.collectAsStateWithLifecycle()
    val visionConfig = remember(configs, roles) { store.configFor(ModelRole.Vision) }
    var page by rememberSaveable { mutableStateOf(openPage ?: SettingsPage.Home) }
    var entry by rememberSaveable { mutableStateOf(openPage) }
    var jumpFrom by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    var jumpTo by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    fun setJump(v: SettingsJump?) { jumpFrom = v?.from; jumpTo = v?.to }
    val pageScrolls = rememberSaveable(saver = PageScrolls.Saver) { PageScrolls() }
    val focusHost = remember { FocusTargetHost() }
    var explaining by remember { mutableStateOf<Problem?>(null) }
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
                SettingsRoute.Capsule -> page = SettingsPage.Capsule
                is SettingsRoute.Conversation -> onOpenConversation?.invoke(route.conversationId)
                is SettingsRoute.ModelRoute -> onOpenModelRoute?.invoke(route.route)
            }
        }
    }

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
    val recommendedTasks = remember { com.shlok.ezer.settings.RecommendedTaskStore.of(context) }
    val shellManager = remember { com.shlok.ezer.cap.phone.PhoneServices.of(context).shellManager }
    val root = remember { shellManager.root }
    val rootState by root.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { root.refresh() }
    val scope = rememberCoroutineScope()
    val sandboxStatus by remember { SandboxState.get(context) }.status.collectAsStateWithLifecycle()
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
    val flags = remember { FeatureFlags.get(context) }
    var splashSkip by remember { mutableStateOf(flags.splashSkip()) }
    var operatingPace by remember { mutableStateOf(flags.operatingPace()) }
    val language = remember { AppLanguage.current(context) }
    var speed by remember { mutableStateOf(flags.speedFlags()) }
    val deviceDirectories = remember { com.shlok.ezer.settings.DeviceDirectoryStore.get(context) }
    val envVars = remember { com.shlok.ezer.settings.EnvVarStore.get(context) }
    val showDeveloper = com.shlok.ezer.platform.AppInfo.of(context).detailedTraces
    val summaries = slots.rowSummaries?.invoke(updateVersion, com.shlok.ezer.platform.AppInfo.of(context).versionName) ?: SettingsRowSummaries(
        mcpServersCount = mcpServers?.servers?.collectAsStateWithLifecycle()?.value?.size,
    )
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
            summaries = summaries,
            onOpenProactive = { page = SettingsPage.Proactive },
            onOpenComputerAccess = { page = SettingsPage.ComputerAccess },
            onOpenMcpServers = { page = SettingsPage.McpServers },
            onOpenMemory = onOpenMemory?.let { { effectiveNavigator.open(SettingsRoute.Memory) } },
            onOpenSkills = onOpenSkills?.let { { effectiveNavigator.open(SettingsRoute.Skills) } },
            onOpenCapsule = { page = SettingsPage.Capsule },
            language = language, onOpenLanguage = { page = SettingsPage.Language },
            onOpenBackup = { page = SettingsPage.Backup },
            onOpenPersonas = onOpenPersonas?.let { { effectiveNavigator.open(SettingsRoute.Personas) } },
            onOpenAdvanced = { page = SettingsPage.Advanced },
            versionName = com.shlok.ezer.platform.AppInfo.of(context).versionName, updateVersion = updateVersion, onOpenAbout = { effectiveNavigator.open(SettingsRoute.About) },
            searchQuery = searchQuery, onSearchQuery = { searchQuery = it },
            searchAvailable = searchAvailable, onOpenSearchResult = openSearchResult,
            scrollState = pageScrolls.of(SettingsPage.Home),
        )
        SettingsPage.Advanced -> AdvancedSettingsContent(
            proxy = proxy, proxyNote = proxy?.let { NetProxyCopy.subtitle(it, browserProxy) }, onOpenProxy = { editingProxy = true },
            sandbox = sandboxStatus, onOpenSandbox = { page = SettingsPage.Sandbox },
            pluginsCount = summaries.pluginsCount, onOpenPlugins = { page = SettingsPage.Plugins },
            showRoot = rootState.suPresent, rootCommands = rootState.commands, onOpenRoot = { page = SettingsPage.Root },
            showDeveloper = showDeveloper, onOpenDeveloper = { page = SettingsPage.Developer },
            onBack = back,
            scrollState = pageScrolls.of(SettingsPage.Advanced),
        )
        SettingsPage.AppAccess -> AppAccessScreen(onBack = back)
        SettingsPage.MessagingChannels -> MessagingChannelsScreen(
            telegramBadge = summaries.telegramBadge,
            onOpenTelegram = { page = SettingsPage.Telegram },
            hasDiscord = summaries.hasDiscord,
            discordBadge = summaries.discordBadge,
            onOpenDiscord = { page = SettingsPage.Discord },
            hasSlack = summaries.hasSlack,
            slackBadge = summaries.slackBadge,
            onOpenSlack = { page = SettingsPage.Slack },
            onBack = back,
            scrollState = pageScrolls.of(SettingsPage.MessagingChannels),
        )
        SettingsPage.Telegram -> slots.telegram?.invoke(back)
        SettingsPage.Discord -> slots.discord?.invoke(back)
        SettingsPage.Slack -> slots.slack?.invoke(back)
        SettingsPage.PhoneOps -> {
            LaunchedEffect(Unit) { shellManager.usbScript.refresh() }
            var folderRoots by remember { mutableStateOf<List<String>>(emptyList()) }
            LaunchedEffect(Unit) {
                folderRoots = withContext(Dispatchers.IO) {
                    buildList {
                        addAll(com.shlok.ezer.cap.sandbox.GrantedFolderFiles(context, deviceDirectories).roots().keys)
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
                    context.showNotice(PhoneSetupCopy.USB_COPIED)
                },
                onGrantShizuku = {
                    if (!shellManager.shizuku.openGrantPermissionOrApp(context)) {
                        slots.onOpenUrl(SHIZUKU_SETUP_GUIDE_URL)
                    }
                },
                onOpenShizukuGuide = { slots.onOpenUrl(SHIZUKU_SETUP_GUIDE_URL) },
                onOpenRoot = { setJump(SettingsJump(SettingsPage.PhoneOps, SettingsPage.Root)); page = SettingsPage.Root },
                splashSkip = splashSkip,
                onSplashSkip = { flags.setSplashSkip(it); splashSkip = it },
                folders = folderRoots,
                onOpenFolders = { page = SettingsPage.DeviceDirectories },
                onOpenSelfCheck = { page = SettingsPage.SelfCheck },
                blockedApps = remember { com.shlok.ezer.settings.AppAccessStore.of(context).state }.collectAsStateWithLifecycle().value.blocked.size,
                onOpenAppAccess = { page = SettingsPage.AppAccess },
                operatingPace = operatingPace, onOpenPace = { page = SettingsPage.AppPace },
                pocketAvailable = remember { com.shlok.ezer.pocket.PocketGuardManager.sensorsAvailable(context) },
                screenOff = {
                    slots.screenOff?.invoke { openPermission(SettingsPage.PhoneOps, it) }
                },
                scrollState = pageScrolls.of(SettingsPage.PhoneOps),
            )
        }
        SettingsPage.Permissions -> PermissionsScreen(status, onBack = back, scrollState = pageScrolls.of(SettingsPage.Permissions), onFix = ::fix, grantNoticeAccess = slots.grantNoticeAccess)
        SettingsPage.AppPace -> AppPaceScreen(operatingPace, onGlobal = { flags.setOperatingPace(it); operatingPace = it }, flags, onBack = back)
        SettingsPage.Language -> LanguageScreen(language, onLanguage = { AppLanguage.set(context, it) }, onBack = back)
        SettingsPage.Recommendations -> slots.recommendations?.invoke(back, onUseSavedTask)
        SettingsPage.Capsule -> slots.capsule?.invoke(back) { page = SettingsPage.CapsuleEntries }
        SettingsPage.CapsuleEntries -> slots.capsuleEntries?.invoke(back)
        SettingsPage.Plugins -> slots.plugins?.invoke(
            back, envVars.changes.collectAsStateWithLifecycle(envVars.all()).value.size, { page = SettingsPage.EnvVars },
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
        SettingsPage.Sandbox -> SandboxScreen(onBack = back, onOpenTerminal = slots.onOpenTerminal)
        SettingsPage.SelfCheck -> slots.selfCheck?.invoke(status, back)
        SettingsPage.ComputerAccess -> slots.computerAccess?.invoke(
            back,
            onOpenConversation?.let { { id -> effectiveNavigator.open(SettingsRoute.Conversation(id)) } },
        )
        SettingsPage.McpServers -> slots.mcpServers?.invoke(back)
        SettingsPage.Root -> RootScreen(helperRow = status.sdkInt >= Prerequisites.MIN_SDK, onBack = back)
        SettingsPage.Developer -> DeveloperOptionsScreen(
            speed, onSpeed = { flags.setSpeed(it); speed = it }, onBack = back,
            grounding = visionConfig?.let { GroundingSetting(it.model, it.capabilities.groundingVerified) },
            onGrounding = { verified -> scope.launch { withContext(Dispatchers.IO) { store.setVisionGroundingVerified(verified) } } },
            onOpenRunStats = { page = SettingsPage.RunStats },
            onOpenProactiveDiag = { page = SettingsPage.ProactiveDiag },
            onMiniAppSelfTest = slots.onMiniAppSelfTest,
            traceRows = slots.developerTraceRows,
            scrollState = pageScrolls.of(SettingsPage.Developer),
        )
        SettingsPage.DeviceDirectories -> slots.deviceDirectories?.invoke(back)
        SettingsPage.RunStats -> slots.runStats?.invoke(back)
        SettingsPage.Proactive -> slots.proactive?.invoke(back) { openPermission(SettingsPage.Proactive, it) }
        SettingsPage.ProactiveDiag -> slots.proactiveDiag?.invoke(back)
        SettingsPage.Backup -> slots.backup?.invoke(back)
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
                    TextButton({ explaining = null }) { Text(S.design.okGotIt) }
                }
            },
            dismissButton = if (e.fix != null) ({ TextButton({ explaining = null }) { Text(S.design.cancel) } }) else null,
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
    summaries: SettingsRowSummaries = SettingsRowSummaries(),
    onOpenProactive: () -> Unit = {},
    onOpenComputerAccess: () -> Unit = {},
    onOpenMcpServers: () -> Unit = {},
    onOpenMemory: (() -> Unit)? = null,
    onOpenSkills: (() -> Unit)? = null,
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
    PageScaffold(S.design.settingsTitle, onBack, scrollState = scrollState, viewportModifier = Modifier.imePadding()) {
        SettingsSearchBar(searchQuery, onSearchQuery)
        Spacer(Modifier.height(12.dp))
        if (searchQuery.isNotBlank()) {
            SettingsSearchResults(searchQuery, remember(searchAvailable) { SettingsSearchIndex.available(searchAvailable) }, onOpenSearchResult)
            return@PageScaffold
        }

        StatusSummary(check, onProblem)

        GroupCard {
            ListRow(EzerIcons.Spark, S.settings.model, first = true, onClick = onOpenModels) {
                RowValue(mainModel ?: S.design.settingsNotSet)
                RowChevron()
            }
        }

        CardGap()
        GroupCard {
            ListRow(EzerIcons.Phone, S.device.settingsPhoneOps, first = true, onClick = onOpenPhoneOps) {
                PhoneOpsPill(status)
                RowChevron()
            }
            permissions?.let { (value, tone) ->
                ListRow(EzerIcons.Shield, S.settings.permissions, onClick = onOpenPermissions, modifier = Modifier.testTag("settings-permissions")) {
                    RowValue(value, tone); RowChevron()
                }
            }
            ListRow(EzerIcons.Ripple, S.design.proactiveTitle, onClick = onOpenProactive) {
                RowValue(if (summaries.readNotices) S.design.stateOn else S.design.stateOff); RowChevron()
            }
            summaries.mcpServersCount?.let { count ->
                ListRow(EzerIcons.Link, S.design.mcpServersTitle, onClick = onOpenMcpServers) {
                    RowValue(S.settings.mcpServersCount(count = count)); RowChevron()
                }
            }
            onOpenSkills?.let { open ->
                ListRow(EzerIcons.Wrench, S.design.memorySkills, onClick = open, modifier = Modifier.testTag("settings-skills")) {
                    summaries.skillsCount?.let { count -> RowValue(S.settings.skillsCount(count = count)) }
                    RowChevron()
                }
            }
        }

        CardGap()
        GroupCard {
            ListRow(EzerIcons.Chats, S.design.messagingChannelsTitle, first = true, onClick = onOpenMessagingChannels) {
                MessagingChannelsSummary(summaries.connectedChannels)
                RowChevron()
            }
            summaries.computerAccess?.let { on ->
                ListRow(EzerIcons.Link, S.design.mcpTitle, onClick = onOpenComputerAccess) {
                    RowValue(if (on && summaries.connectedAis > 0) S.settings.connectAisInUse(count = summaries.connectedAis)
                        else (if (on) S.design.stateOn else S.design.stateOff))
                    RowChevron()
                }
            }
        }

        if (onOpenPersonas != null || onOpenMemory != null) {
        CardGap()
        GroupCard {
            onOpenPersonas?.let { open ->
                val personas = (LocalContext.current.applicationContext as? com.shlok.ezer.settings.PersonaStore.Owner)?.personas
                ListRow(EzerIcons.Person, S.design.personaTitle, first = true, onClick = open) {
                    if (personas != null) RowValue(personaSummaryValue(personas))
                    RowChevron()
                }
            }
            onOpenMemory?.let { open ->
                ListRow(
                    EzerIcons.Book, S.design.memoryMemory, first = onOpenPersonas == null, onClick = open,
                    modifier = Modifier.testTag("settings-memory"),
                ) {
                    summaries.memoryCount?.let { count -> RowValue(S.settings.memoryCount(count = count)) }
                    RowChevron()
                }
            }
        }
        }

        CardGap()
        GroupCard {
            ListRow(EzerIcons.Ring, S.design.capsuleSettingsTitle, first = true, onClick = onOpenCapsule) {
                if (summaries.capsuleModeLabel.isNotEmpty()) RowValue(summaries.capsuleModeLabel)
                RowChevron()
            }
            ListRow(EzerIcons.Globe, S.settings.languageAppearance, onClick = onOpenLanguage) {
                RowValue(languageLabel(language))
                RowChevron()
            }
        }

        CardGap()
        GroupCard {
            onOpenBackup?.let {
                ListRow(EzerIcons.Data, S.design.backupTitle, first = true, onClick = it) { RowChevron() }
            }
            ListRow(EzerIcons.Sliders, S.settings.advanced, first = onOpenBackup == null, onClick = onOpenAdvanced) { RowChevron() }
        }

        CardGap()
        GroupCard {
            ListRow(EzerIcons.Info, S.design.settingsAbout, first = true, onClick = onOpenAbout) {
                summaries.aboutTrailing?.let { it() }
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
    PageScaffold(S.settings.advanced, onBack, scrollState = scrollState) {
        val sandboxRow = sandbox?.takeIf { it !is SandboxStatus.Unsupported }
        if (pluginsCount != null || sandboxRow != null || showRoot) {
            GroupLabel(S.settings.extensions)
            GroupCard {
                var first = true
                fun take(): Boolean = first.also { first = false }
                pluginsCount?.let {
                    ListRow(EzerIcons.Cube, S.design.pluginsTitle, first = take(), onClick = onOpenPlugins) {
                        RowValue(S.settings.pluginsCount(count = it)); RowChevron()
                    }
                }
                if (sandboxRow != null) {
                    ListRow(EzerIcons.Terminal, S.settings.sandbox, S.settings.sandboxSub, first = take(), onClick = onOpenSandbox) {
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
        GroupLabel(S.settings.advancedOther)
        GroupCard {
            var first = true
            fun take(): Boolean = first.also { first = false }
            proxy?.let {
                ListRow(EzerIcons.Cloud, NetProxyCopy.TITLE, proxyNote, first = take(), onClick = onOpenProxy) {
                    RowValue(NetProxyCopy.value(it)); RowChevron()
                }
            }
            if (showDeveloper) {
                ListRow(EzerIcons.Code, S.settings.developer, first = take(), onClick = onOpenDeveloper) { RowChevron() }
            }
        }
    }
}

@Composable
private fun PhoneOpsPill(status: SystemStatus) {
    when {
        status.sdkInt < Prerequisites.MIN_SDK -> StatusPill(S.settings.pillUnsupported, PillTone.Neutral)
        status.builtinShell == BuiltinShellStatus.Running && status.accessibility == AccessibilityState.On -> StatusPill(S.settings.pillAvailable, PillTone.Ok)
        else -> StatusPill(S.settings.pillNeedsAttention, PillTone.Warn)
    }
}

private fun sandboxValue(s: SandboxStatus): String = when (s) {
    is SandboxStatus.Ready -> S.settings.sandboxReady
    is SandboxStatus.Installing -> S.settings.sandboxPreparing
    is SandboxStatus.Broken -> S.settings.pillNeedsAttention
    else -> S.settings.sandboxNotPrepared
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
