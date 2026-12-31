package com.shlok.ezer.settings.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shlok.ezer.cap.phone.a11y.ScreenAccessibility
import com.shlok.ezer.cap.phone.setup.PhoneSetupCopy
import com.shlok.ezer.cap.sandbox.SandboxState
import com.shlok.ezer.cap.web.WebProxy
import com.shlok.ezer.contracts.AccessibilityState
import com.shlok.ezer.contracts.SettingsFocusKey
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.engine.agent.loop.SpeedFlags
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.sandbox.SandboxStatus
import com.shlok.ezer.i18n.AppLanguage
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
import com.shlok.ezer.settings.ui.models.edit
import com.shlok.ezer.settings.ui.models.refresh
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.device
import com.shlok.ezer.strings.settings
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.FocusTargetHost
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.LocalFocusTarget
import com.shlok.ezer.ui.components.NavSlide
import com.shlok.ezer.ui.components.PageBack
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.PageScrolls
import com.shlok.ezer.ui.components.PillTone
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.StateCard
import com.shlok.ezer.ui.components.StatusPill
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.components.ValueTone
import com.shlok.ezer.ui.components.focusHighlightTarget
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SHIZUKU_SETUP_GUIDE_URL = "https://shizuku.rikka.app/guide/setup/"
private const val SHIZUKU_SITE_URL = "https://shizuku.rikka.app/"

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
    val place = rememberSettingsPlace(openPage)
    var trail by place::trail
    val page = trail.page
    fun open(to: SettingsPage) { trail = trail.open(to) }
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
                SettingsRoute.Calls, is SettingsRoute.CallsAt -> onOpenModels()
                SettingsRoute.Capsule -> open(SettingsPage.Capsule)
                is SettingsRoute.Conversation -> onOpenConversation?.invoke(route.conversationId)
                is SettingsRoute.ModelRoute -> onOpenModelRoute?.invoke(route.route)
                is SettingsRoute.ModelsAt -> { route.place.ask(); onOpenModels() }
                SettingsRoute.WebSearch -> open(SettingsPage.WebSearch)
            }
        }
    }

    var opened by remember { mutableStateOf(false) }
    LaunchedEffect(openPage) {
        if (openPage != null) {
            focusHost.clear()
            openFocus?.let(focusHost::request)
            // Asked for while the settings are open: back returns to the page it was asked on.
            trail = if (opened) trail.open(openPage) else SettingsTrail.from(openPage)
            onPageOpened()
        }
        opened = true
    }

    fun fix(f: Fix) = when (f) {
        Fix.AddModel -> effectiveNavigator.open(SettingsRoute.Models)
        Fix.OpenPhoneHelper -> { focusHost.request(SettingsFocusKey.SHIZUKU); open(SettingsPage.PhoneOps) }
        else -> onFix(f)
    }
    val onProblem: (Problem) -> Unit = { p -> StatusCopy.directFix(p)?.let(::fix) ?: run { explaining = p } }
    fun openPermission(key: String) {
        focusHost.request(key)
        open(SettingsPage.Permissions)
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
    val shizukuStart by shellManager.shizukuStarter.state.collectAsStateWithLifecycle()
    var splashSkip by remember { mutableStateOf(flags.splashSkip()) }
    val phonePause by remember { flags.phonePauseChanges() }.collectAsStateWithLifecycle(remember { flags.phonePause() })
    var operatingPace by remember { mutableStateOf(flags.operatingPace()) }
    var language by remember { mutableStateOf(AppLanguage.tag(context)) }
    var speed by remember { mutableStateOf(flags.speedFlags()) }
    val deviceDirectories = remember { com.shlok.ezer.settings.DeviceDirectoryStore.get(context) }
    val approvals = remember { com.shlok.ezer.settings.ApprovalPrefs.get(context) }
    val approval by remember { approvals.changes() }.collectAsStateWithLifecycle(remember { approvals.mode() })
    val blockedApps = remember { com.shlok.ezer.settings.AppAccessStore.of(context).state }.collectAsStateWithLifecycle().value.blocked.size
    val envVars = remember { com.shlok.ezer.settings.EnvVarStore.get(context) }
    val showDeveloper = com.shlok.ezer.platform.AppInfo.of(context).detailedTraces
    val summaries = slots.rowSummaries?.invoke(updateVersion, com.shlok.ezer.platform.AppInfo.of(context).versionName) ?: SettingsRowSummaries(
        mcpServersCount = mcpServers?.servers?.collectAsStateWithLifecycle()?.value?.size,
    )
    val back: () -> Unit = {
        focusHost.clear()
        trail.back()?.let { trail = it } ?: onBack()
    }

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
    var searchRecent by remember { mutableStateOf(flags.settingsFound()) }
    val openSearchResult: (SettingsSearchEntry) -> Unit = { entry ->
        val found = entry.destination
        flags.addSettingFound(entry.id)
        searchRecent = flags.settingsFound()
        focusHost.clear()
        (found as? SettingsDestination.Page)?.item?.let(focusHost::request)
        val way = found.way()
        place.follow(way)
        way.routes.forEach(effectiveNavigator::open)
        if (found == SettingsDestination.Proxy) editingProxy = true
    }

    LaunchedEffect(SettingsFinder.asked) {
        val asked = SettingsFinder.take() ?: return@LaunchedEffect
        SettingsSearchIndex.available(searchAvailable, slots.search).find { it.id == asked }?.let(openSearchResult)
    }

    fun visible(page: SettingsPage) = when {
        !showDeveloper && (page == SettingsPage.Developer || page == SettingsPage.RunStats || page == SettingsPage.ProactiveDiag) -> SettingsPage.Home
        page == SettingsPage.Root && !rootState.suPresent -> SettingsPage.App
        else -> page
    }
    // The first page of the trail leaves settings, which the shell shows.
    val before = trail.back()?.let { PageBack(ShownPage(visible(it.page), it.pages.size), back) }
    CompositionLocalProvider(LocalFocusTarget provides focusHost) {
    NavSlide(ShownPage(visible(page), trail.pages.size), depth = { it.depth }, back = before) { shown ->
    when (shown.page) {
        SettingsPage.Home -> SettingsContent(
            status = status, androidRelease = androidRelease,
            mainModel = roles.main?.let { id -> configs.firstOrNull { it.id == id } }?.let(ProviderConnection::displayName)
                ?: roles.mainGroup?.let { id -> groups.firstOrNull { it.id == id }?.name },
            onBack = onBack, onProblem = onProblem, onOpenModels = { effectiveNavigator.open(SettingsRoute.Models) },
            onOpenSection = { open(it) },
            permissions = permissionsSummary(status), summaries = summaries, updateVersion = updateVersion,
            searchQuery = searchQuery, onSearchQuery = { searchQuery = it },
            searchAvailable = searchAvailable, searchExtras = slots.search, searchRecent = searchRecent, onOpenSearchResult = openSearchResult,
            scrollState = pageScrolls.of(SettingsPage.Home),
        )
        SettingsPage.Assistant -> AssistantSettings(
            summaries, onBack = back, onOpenPage = { open(it) },
            onOpenPersonas = onOpenPersonas?.let { { effectiveNavigator.open(SettingsRoute.Personas) } },
            onOpenMemory = onOpenMemory?.let { { effectiveNavigator.open(SettingsRoute.Memory) } },
            onOpenSkills = onOpenSkills?.let { { effectiveNavigator.open(SettingsRoute.Skills) } },
            scrollState = pageScrolls.of(SettingsPage.Assistant),
        )
        SettingsPage.VoiceCalls -> VoiceCallsSettings(
            onBack = back, onOpen = effectiveNavigator::open, scrollState = pageScrolls.of(SettingsPage.VoiceCalls), callsOn = summaries.callsOn, callStepsLeft = summaries.callStepsLeft, handsFree = slots.handsFree,
        )
        SettingsPage.Connections -> ConnectionsSettings(
            summaries, onBack = back, onOpenPage = { open(it) }, scrollState = pageScrolls.of(SettingsPage.Connections),
        )
        SettingsPage.Safety -> SafetySettings(
            permissions = permissionsSummary(status), blockedApps = blockedApps, onBack = back,
            onOpenPage = ::open,
            scrollState = pageScrolls.of(SettingsPage.Safety),
            approval = approval, onApproval = approvals::setMode,
        )
        // Links to the former "Advanced" page end here, where its rows are now.
        SettingsPage.App, SettingsPage.Advanced -> AppSettings(
            summaries, language, onBack = back, onOpenPage = { open(it) },
            onOpenAbout = { effectiveNavigator.open(SettingsRoute.About) },
            tools = AppToolRows(
                proxy, proxy?.let { NetProxyCopy.subtitle(it, browserProxy) }, sandboxStatus, summaries.pluginsCount,
                root = rootState.suPresent, rootCommands = rootState.commands, developer = showDeveloper,
            ),
            onOpenProxy = { editingProxy = true }, scrollState = pageScrolls.of(SettingsPage.App),
        )
        SettingsPage.AppAccess -> AppAccessScreen(onBack = back)
        SettingsPage.People -> PeopleScreen(onBack = back)
        SettingsPage.Trusted -> TrustedScreen(onBack = back)
        SettingsPage.MessagingChannels -> MessagingChannelsScreen(
            telegramBadge = summaries.telegramBadge,
            onOpenTelegram = { open(SettingsPage.Telegram) },
            hasDiscord = summaries.hasDiscord,
            discordBadge = summaries.discordBadge,
            onOpenDiscord = { open(SettingsPage.Discord) },
            hasSlack = summaries.hasSlack,
            slackBadge = summaries.slackBadge,
            onOpenSlack = { open(SettingsPage.Slack) },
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
                        if (deviceDirectories.download().enabled) add(com.shlok.ezer.core.sandbox.FolderFiles.DOWNLOAD)
                    }
                }
            }
            val usbCommand = remember { shellManager.usbScript.command() }
            PhoneOpsScreen(
                status, androidRelease, onProblem, onBack = back,
                onRefreshShizuku = { shellManager.refreshShizukuAsync() },
                wirelessActions = WirelessActions(
                    onGuided = { onFix(Fix.OpenPhoneSetup) }, onPairAgain = { onFix(Fix.RepairPhoneHelper) }, onFix = onFix,
                ),
                rootPresent = rootState.suPresent,
                usbCommand = usbCommand,
                onCopyUsbCommand = {
                    context.getSystemService(android.content.ClipboardManager::class.java)
                        .setPrimaryClip(android.content.ClipData.newPlainText(PhoneSetupCopy.USB_TITLE, usbCommand))
                    context.showNotice(PhoneSetupCopy.USB_COPIED)
                },
                shizukuActions = ShizukuActions(
                    onStart = shellManager::startShizuku,
                    onSetUp = { shellManager.startShizuku(); onFix(Fix.OpenPhoneSetup) },
                    start = shizukuStart,
                    onGet = { slots.onOpenUrl(SHIZUKU_SITE_URL) },
                    onOpen = { if (!shellManager.shizuku.openShizukuApp(context)) slots.onOpenUrl(SHIZUKU_SETUP_GUIDE_URL) },
                    onWirelessDebugging = { onFix(Fix.OpenWirelessDebugging) },
                    onAllow = { if (!shellManager.shizuku.openGrantPermissionOrApp(context)) slots.onOpenUrl(SHIZUKU_SETUP_GUIDE_URL) },
                    onRetry = { onFix(Fix.RetryPhoneHelper) },
                    onGuide = { slots.onOpenUrl(SHIZUKU_SETUP_GUIDE_URL) },
                ),
                onOpenRoot = { open(SettingsPage.Root) },
                splashSkip = splashSkip,
                onSplashSkip = { flags.setSplashSkip(it); splashSkip = it },
                phonePause = phonePause,
                onPhonePause = flags::setPhonePause,
                folders = folderRoots,
                onOpenFolders = { open(SettingsPage.DeviceDirectories) },
                permissions = permissionsSummary(status), onOpenPermissions = { open(SettingsPage.Permissions) },
                onOpenSelfCheck = { open(SettingsPage.SelfCheck) },
                operatingPace = operatingPace, onOpenPace = { open(SettingsPage.AppPace) },
                pocketAvailable = remember { com.shlok.ezer.pocket.PocketGuardManager.sensorsAvailable(context) },
                screenOff = {
                    slots.screenOff?.invoke { openPermission(it) }
                },
                scrollState = pageScrolls.of(SettingsPage.PhoneOps),
            )
        }
        SettingsPage.Permissions -> PermissionsScreen(status, onBack = back, scrollState = pageScrolls.of(SettingsPage.Permissions), onFix = ::fix, grantNoticeAccess = slots.grantNoticeAccess)
        SettingsPage.AppPace -> AppPaceScreen(operatingPace, onGlobal = { flags.setOperatingPace(it); operatingPace = it }, flags, onBack = back)
        SettingsPage.Language -> LanguageScreen(language, onLanguage = { AppLanguage.setTag(context, it); language = it }, onBack = back)
        SettingsPage.Recommendations -> slots.recommendations?.invoke(back, onUseSavedTask)
        SettingsPage.Capsule -> slots.capsule?.invoke(back) { open(SettingsPage.CapsuleEntries) }
        SettingsPage.CapsuleEntries -> slots.capsuleEntries?.invoke(back)
        SettingsPage.Plugins -> slots.plugins?.invoke(
            back, envVars.changes.collectAsStateWithLifecycle(envVars.all()).value.size,
            { open(SettingsPage.EnvVars) },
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
            onOpenRunStats = { open(SettingsPage.RunStats) },
            onOpenProactiveDiag = {
                open(SettingsPage.ProactiveDiag)
            },
            onMiniAppSelfTest = slots.onMiniAppSelfTest,
            traceRows = slots.developerTraceRows,
            scrollState = pageScrolls.of(SettingsPage.Developer),
        )
        SettingsPage.DeviceDirectories -> slots.deviceDirectories?.invoke(back)
        SettingsPage.RunStats -> slots.runStats?.invoke(back)
        SettingsPage.Proactive -> slots.proactive?.invoke(back) { openPermission(it) }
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

internal fun notificationsFix(status: SystemStatus): Fix = when {
    !status.notificationsAllowed -> Fix.AllowNotifications
    status.attentionLowered -> Fix.OpenAttentionChannel
    status.resultLowered -> Fix.OpenResultChannel
    else -> Fix.AllowNotifications
}
