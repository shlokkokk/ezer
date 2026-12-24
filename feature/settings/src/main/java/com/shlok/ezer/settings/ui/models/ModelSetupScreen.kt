package com.shlok.ezer.settings.ui.models

import com.shlok.ezer.ui.components.rememberLeave
import com.shlok.ezer.core.model.chatgpt.ChatGptAuth
import com.shlok.ezer.core.model.oauth.OpenRouterAuth
import com.shlok.ezer.voice.SystemSpeech
import com.shlok.ezer.settings.ChatGptSignIns
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.settings.ModelContextSettings
import com.shlok.ezer.settings.DecisionSettings
import com.shlok.ezer.settings.ModelOption
import com.shlok.ezer.settings.ModelOptions
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.VoiceChoice
import com.shlok.ezer.voice.model.VoiceCatalogSnapshot
import com.shlok.ezer.settings.VoiceSettings
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.PageBackground
import com.shlok.ezer.ui.components.PageIntro
import com.shlok.ezer.ui.components.ProgressDots
import com.shlok.ezer.ui.components.TopBar
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.settings.ui.JevSettingsScreen
import com.shlok.ezer.settings.ui.UsageCopy
import com.shlok.ezer.contracts.Onboarding
import com.shlok.ezer.contracts.OnboardingStep
import com.shlok.ezer.ui.components.NavSlide
import com.shlok.ezer.ui.components.Page
import com.shlok.ezer.ui.components.rememberPageStates
import com.shlok.ezer.ui.openInBrowser
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.device
import com.shlok.ezer.strings.settings

@Composable
fun ModelSetupScreen(
    store: ProviderStore, onboarding: Boolean, onBack: () -> Unit, onDone: () -> Unit,
    
    onOpenImage: (() -> Unit)? = null,
    
    onOpenVideo: (() -> Unit)? = null,
    
    onOpenUsage: (() -> Unit)? = null,
    
    onOpenVoiceCatalog: (() -> Unit)? = null,
    
    onOpenWebSearch: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val vm = remember {
        val signIns = (context.applicationContext as? com.shlok.ezer.settings.ChatGptSignIns.Owner)?.chatGptSignIn ?: ChatGptSignIns(scope)
        val voiceModels = com.shlok.ezer.voice.model.VoiceModelEnvironment.get(context.applicationContext)
        val voiceAccounts = voiceModels.credentialStore?.let {
            com.shlok.ezer.voice.model.VoiceAccountManager(voiceModels.catalog, it)
        }
        ModelSetupViewModel(
            store, scope, browser = AndroidSignInBrowser(context.applicationContext), signIns = signIns,
            speech = (context.applicationContext as? com.shlok.ezer.voice.SpeechSettings.Owner)?.speech,
            systemSpeech = {
                val silent = (context.applicationContext as? com.shlok.ezer.voice.SpeechSettings.Owner)?.speech?.systemSilent?.value ?: false
                SystemSpeech.capability(context.applicationContext, silent)
            },
            voiceAccounts = voiceAccounts,
        )
    }
    val ui by vm.state.collectAsStateWithLifecycle()
    val liveVoiceCatalog = if (onOpenVoiceCatalog != null) {
        remember { com.shlok.ezer.voice.model.VoiceModelEnvironment.get(context) }.catalog.state.collectAsStateWithLifecycle().value
    } else null
    val start = remember { if (onboarding) null else ModelsPlace.take() }
    var picking by rememberSaveable { mutableStateOf<ModelRole?>(null) }
    var pickingFallbackRole by rememberSaveable { mutableStateOf<ModelRole?>(null) }
    var pickingFallbackSlot by rememberSaveable { mutableStateOf<Int?>(null) }
    var groupsOpen by rememberSaveable { mutableStateOf(start == ModelsPlace.Groups) }
    var groupEditing by rememberSaveable { mutableStateOf<String?>(null) }
    var openProvider by rememberSaveable { mutableStateOf<String?>(null) }
    var allModels by rememberSaveable { mutableStateOf(false) }
    var openDecision by rememberSaveable { mutableStateOf(start == ModelsPlace.Decision) }
    var compareOpen by rememberSaveable { mutableStateOf(start == ModelsPlace.Compare) }
    var roleOpen by rememberSaveable { mutableStateOf(start?.role) }
    var showProviders by rememberSaveable { mutableStateOf(start == ModelsPlace.Providers) }
    var providersFilter by rememberSaveable { mutableStateOf<VendorFilter?>(null) }
    var formOnly by rememberSaveable { mutableStateOf<List<String>?>(null) }
    fun openKeyForm(presets: List<String>, preset: String) {
        formOnly = presets
        vm.selectPreset(preset)
        vm.openForm()
    }
    var accountsSheet by rememberSaveable { mutableStateOf(false) }
    val requested by VendorDirectoryRequest.pending.collectAsStateWithLifecycle()
    LaunchedEffect(requested) {
        val ask = requested ?: return@LaunchedEffect
        VendorDirectoryRequest.pending.value = null
        if (onOpenImage == null) return@LaunchedEffect
        showProviders = true
        val v = com.shlok.ezer.settings.Vendors.byId(ask.vendor)
        if (v != null && v.presets.isNotEmpty()) {
            providersFilter = null
            openKeyForm(v.presets, v.presets.first())
        } else {
            providersFilter = VendorFilter.of(ask.ability)
        }
    }
    var providerCount by remember { mutableStateOf(ui.providers.size) }
    LaunchedEffect(ui.providers.size, ui.formOpen) {
        if (!ui.formOpen) {
            if (ui.providers.size > providerCount && showProviders &&
                (onboarding || picking != null || pickingFallbackSlot != null)
            ) {
                showProviders = false
                providersFilter = null
            }
            providerCount = ui.providers.size
        }
    }
    var formWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(ui.formOpen) { if (formWasOpen && !ui.formOpen) formOnly = null; formWasOpen = ui.formOpen }
    val searchSettings = remember { if (onOpenWebSearch != null) com.shlok.ezer.settings.WebSearchSettings.get(context) else null }
    var signInSheet by rememberSaveable { mutableStateOf<SignInKind?>(null) }

    LaunchedEffect(ui.signedInProvider) {
        val id = ui.signedInProvider ?: return@LaunchedEffect
        signInSheet = null
        if (picking == null && pickingFallbackSlot == null) {
            openProvider = id
            allModels = false
            showProviders = false
            providersFilter = null
        } else if (showProviders) {
            showProviders = false
            providersFilter = null
        }
        vm.signedInShown()
    }
    LaunchedEffect(ui.chatGptAccount?.signedIn, ui.chatGptSignIn) {
        if (signInSheet == SignInKind.ChatGpt && ui.chatGptAccount?.signedIn == true && ui.chatGptSignIn == ListState.Idle) signInSheet = null
    }

    val provider = openProvider?.let { id -> ui.providers.firstOrNull { it.id == id } }
    val role = picking
    val directoryActions = VendorDirectoryActions(
        pick = { v ->
            val connected = ui.providers.firstOrNull { com.shlok.ezer.settings.Vendors.of(it) == v }
            when {
                connected != null -> { openProvider = connected.id; allModels = false }
                v.presets.isNotEmpty() -> openKeyForm(v.presets, v.presets.first())
                v.voice != null -> onOpenVoiceCatalog?.invoke()
                v.search != null -> onOpenWebSearch?.invoke()
                else -> { VideoVendorRequest.pending.value = v.id; onOpenVideo?.invoke() }
            }
        },
        signIn = { accountsSheet = true },
        local = { openKeyForm(LOCAL_PRESETS, LOCAL_PRESETS.first()) },
        custom = { com.shlok.ezer.settings.ProviderPresets.custom.label.let { openKeyForm(listOf(it), it) } },
    )
    val actions = ModelSetupActions(
        selectPreset = vm::selectPreset, setKind = vm::setKind, setBaseUrl = vm::setBaseUrl, setAccountId = vm::setAccountId, setApiKey = vm::setApiKey,
        setModel = vm::setModel, setManual = vm::setManual, setName = vm::setName, setNickname = vm::setNickname,
        testAndSave = vm::testAndSave,
        saveUntested = vm::saveWithoutTest,
        openForm = vm::openForm, closeForm = vm::closeForm,
        openProvider = {
            if (ui.formOpen) vm.closeForm()
            openProvider = it
            allModels = false
        }, openRole = { if (onboarding) picking = it else roleOpen = it }, pickRole = { if (!onboarding) roleOpen = it; picking = it },
        openDirectory = { providersFilter = it; showProviders = true },
        directory = directoryActions.takeIf { onboarding },
        openProviders = { providersFilter = null; showProviders = true },
        openGroups = { groupsOpen = true },
        next = onDone, openVoiceCatalog = onOpenVoiceCatalog, openImage = onOpenImage, openVideo = onOpenVideo, openUsage = onOpenUsage,
        openDecision = { openDecision = true }, openCompare = { compareOpen = true }, openSignIn = { signInSheet = it },
        openWebSearch = onOpenWebSearch,
    )
    val base: ModelSubPage = when {
        pickingFallbackSlot != null -> ModelSubPage.FallbackPick(pickingFallbackRole ?: ModelRole.Main, pickingFallbackSlot!!)
        role != null -> ModelSubPage.RolePick(role, if (roleOpen == null) 1 else 2)
        roleOpen != null -> ModelSubPage.Role(roleOpen!!)
        else -> ModelSubPage.Main
    }
    val under: ModelSubPage = if (showProviders) ModelSubPage.Providers(base.depth + 1) else base
    val origin: ModelSubPage = when {
        compareOpen -> ModelSubPage.Compare
        openDecision -> ModelSubPage.Decision
        groupEditing != null -> ModelSubPage.GroupEdit(groupEditing ?: "", under.depth + 2)
        groupsOpen -> ModelSubPage.Groups(under.depth + 1)
        provider != null && allModels -> ModelSubPage.AllModels(provider.id, under.depth + 2)
        provider != null -> ModelSubPage.Detail(provider.id, under.depth + 1)
        else -> under
    }
    val subPage = if (ui.formOpen) ModelSubPage.AddProvider(origin.depth + 1, formOnly) else origin
    var heldProviders by remember { mutableStateOf(ui.providers) }
    if (ui.providers.isNotEmpty()) heldProviders = ui.providers
    var heldUi by remember { mutableStateOf(ui) }
    if (ui.formOpen) heldUi = ui
    val pageStates = rememberPageStates()
    NavSlide(subPage, depth = { it.depth }, states = pageStates) { page ->
    when (page) {
        is ModelSubPage.AddProvider -> {
            val shown = if (ui.formOpen) ui else heldUi
            val close = {
                if (ui.saved != null && showProviders && (onboarding || picking != null || pickingFallbackSlot != null)) {
                    showProviders = false
                    providersFilter = null
                }
                vm.closeForm()
            }
            val leave = rememberLeave(ui.formOpen && shown.form.apiKey.isNotBlank() && ui.saved == null, onLeave = close)
            BackHandler(onBack = leave)
            val presets = page.only ?: listOf(shown.form.preset)
            val vendor = com.shlok.ezer.settings.Vendors.byPreset(presets.first())
            val title = when {
                vendor != null -> vendor.name
                presets.all { AddForm.presetFor(it).selfHosted } -> S.settings.vendorLocal
                presets == listOf(com.shlok.ezer.settings.ProviderPresets.custom.label) -> S.settings.vendorCustom
                else -> ModelsCopy.ADD_PROVIDER
            }
            Page(title, onBack = leave) {
                VendorKeyForm(shown, actions, presets, vendor, VendorFormActions(
                    useCustomUrl = vm::useCustomUrl, testAndSave = { vm.testAndSave(stay = true) }, done = close,
                ))
            }
        }
        is ModelSubPage.Compare -> CompareModelsScreen(store, onBack = { compareOpen = false })
        is ModelSubPage.Decision -> JevSettingsScreen(remember { DecisionSettings.get(context) }, onBack = { openDecision = false })
        is ModelSubPage.Detail, is ModelSubPage.AllModels -> {
            val pid = if (page is ModelSubPage.Detail) page.id else (page as ModelSubPage.AllModels).id
            val p = ui.providers.firstOrNull { it.id == pid } ?: heldProviders.firstOrNull { it.id == pid }
            if (p != null) {
                LaunchedEffect(p.id) { vm.ensureListed() }
                val accountKind = when {
                    p.kind == ProviderConfig.Kind.Xai -> SignInKind.Xai
                    p.signIn == ProviderStore.OPENROUTER_SIGN_IN -> SignInKind.OpenRouter
                    else -> null
                }
                val detailActions = ProviderDetailActions(
                    refresh = { vm.refresh(p.id) }, changeKey = { vm.changeKey(p.id, it) },
                    addKey = { vm.addProviderKey(p.id, it) },
                    removeKey = { vm.removeProviderKey(p.id, it) },
                    reactivateKeys = { vm.reactivateProviderKeys(p.id) },
                    remove = { vm.removeProvider(p.id); openProvider = null; allModels = false },
                    use = { r, model, done -> vm.useFromProvider(r, p.id, model, done) },
                    clearPick = vm::clearManualPick,
                    setVision = { model, sees -> vm.setModelVision(p.id, model, sees) },
                    setServiceTier = { model, tier -> vm.setModelServiceTier(p.id, model, tier) },
                    showAll = { allModels = true },
                    retestModel = { model -> vm.retestModel(p.id, model) },
                    voiceUsage = vm::providerVoiceUsage,
                    signIn = { if (accountKind != null) signInSheet = accountKind else vm.signInWithChatGpt() },
                    signOut = { if (accountKind != null) vm.signOutAccount(p.id) else vm.signOutChatGpt(p.id) },
                    manageUsage = {
                        openInBrowser(context, when (accountKind) {
                            SignInKind.Xai -> ModelsCopy.ACCOUNT_MANAGE_URL
                            SignInKind.OpenRouter -> OpenRouterAuth.KEYS_PAGE
                            else -> ChatGptAuth.USAGE_URL
                        })
                    },
                    useAsMain = { vm.useAsMain(p.id) },
                    rename = { vm.renameProvider(p.id, it) },
                    updateBaseUrl = { vm.updateBaseUrl(p.id, it) },
                )
                if (page is ModelSubPage.AllModels) {
                    BackHandler { allModels = false }
                    AllModelsContent(ui, p, detailActions, onBack = { allModels = false })
                } else {
                    BackHandler { openProvider = null }
                    ProviderDetailContent(ui, p, detailActions, onBack = { openProvider = null })
                }
            }
        }
        is ModelSubPage.Role -> {
            BackHandler { roleOpen = null }
            ModelRolePage(
                ui, page.role,
                RolePageActions(
                    choose = { picking = page.role },
                    editGroup = { groupEditing = it },
                    pickBackup = { pickingFallbackRole = page.role; pickingFallbackSlot = it },
                    removeBackup = { vm.clearFallback(page.role, it) },
                    moveBackup = { from, to -> vm.moveFallback(page.role, from, to) },
                    setReasoningEffort = { vm.setReasoningEffort(page.role, it) },
                    setModelContext = vm::setModelContext,
                ),
                onBack = { roleOpen = null },
            )
        }
        is ModelSubPage.Groups -> {
            BackHandler { groupsOpen = false }
            ModelGroupsScreen(
                ui, onBack = { groupsOpen = false },
                onNew = { groupEditing = "" },
                onEdit = { groupEditing = it },
            )
        }
        is ModelSubPage.GroupEdit -> {
            BackHandler { groupEditing = null }
            ModelGroupEditorScreen(
                ui, page.id.takeIf { it.isNotEmpty() },
                onBack = { groupEditing = null },
                onSave = { vm.saveGroup(it) },
                onDelete = { vm.deleteGroup(it) },
                ensureConfig = { p, m -> vm.ensureConfig(p, m) },
                onSetContext = vm::setModelContext,
            )
        }
        is ModelSubPage.Providers -> {
            val close = { showProviders = false; providersFilter = null }
            BackHandler(onBack = close)
            Page(ModelsCopy.PROVIDERS, onBack = close) {
                val added = AddedVendors(ui.providers, liveVoiceCatalog, remember(ui.providers) { searchSettings?.get() })
                VendorProvidersSection(ui, actions, added, directoryActions, providersFilter ?: VendorFilter.All)
            }
        }
        is ModelSubPage.FallbackPick -> {
            val role = page.role
            val slot = page.slot
            BackHandler { pickingFallbackSlot = null; pickingFallbackRole = null }
            LaunchedEffect(role, slot) { vm.ensureListed(); vm.clearManualPick() }
            RolePickerContent(
                ui, role,
                RolePickerActions(
                    pick = { pid, model ->
                        vm.pickFallback(role, slot, pid, model) {
                            pickingFallbackSlot = null
                            pickingFallbackRole = null
                        }
                    },
                    pickManual = { pid, model ->
                        vm.pickFallbackManual(role, slot, pid, model) {
                            pickingFallbackSlot = null
                            pickingFallbackRole = null
                        }
                    },
                    addProvider = { providersFilter = VendorFilter.Chat; showProviders = true },
                ),
                onBack = { pickingFallbackSlot = null; pickingFallbackRole = null },
                titleOverride = ModelsCopy.fallbackLabel(role, slot),
                hintOverride = "",
                pickedOverride = { pid, model ->
                    ui.roles.fallbacks(role).getOrNull(slot)?.let { id -> ui.configs.firstOrNull { it.id == id } }
                        ?.let { it.providerId == pid && it.model == model } == true
                },
                exclude = { pid, model ->
                    val primaryCfg = ui.configs.firstOrNull { it.id == ui.roles.resolve(role) }
                    primaryCfg != null && primaryCfg.providerId == pid && primaryCfg.model == model
                },
                clearAction = { vm.clearFallback(role, slot); pickingFallbackSlot = null; pickingFallbackRole = null },
                clearSelected = ui.roles.fallbacks(role).getOrNull(slot) == null,
            )
        }
        is ModelSubPage.RolePick -> {
            val role = page.role
            BackHandler { picking = null }
            LaunchedEffect(role) { vm.ensureListed(); vm.clearManualPick() }
            RolePickerContent(
                ui, role,
                RolePickerActions(
                    pick = { pid, model -> vm.pick(role, pid, model) { picking = null } },
                    pickManual = { pid, model -> vm.pickManual(role, pid, model) { picking = null } },
                    choose = { vm.choose(role, it); picking = null },
                    chooseGroup = { vm.chooseGroup(role, it); picking = null },
                    manageGroups = { groupsOpen = true },
                    addProvider = { providersFilter = VendorFilter.Chat; showProviders = true },
                ),
                onBack = { picking = null },
            )
        }
        is ModelSubPage.Main -> {
            if (ui.chatGptWelcome) ChatGptWelcome(vm::dismissChatGptWelcome)
            BackHandler(onBack = onBack)
            ModelSetupContent(ui, onboarding, actions, onBack)
        }
    }
    }

    if (accountsSheet) AccountsSheet(
        ui, onOpen = { accountsSheet = false; signInSheet = it },
        openProvider = { accountsSheet = false; openProvider = it; allModels = false },
        dismiss = { accountsSheet = false },
    )
    signInSheet?.let { kind ->
        SignInSheet(
            ui, kind,
            SignInSheetActions(
                start = { k -> k.account?.let(vm::signInWithAccount) ?: vm.signInWithChatGpt() },
                cancel = { k -> if (k.account != null) vm.cancelAccountSignIn() else vm.cancelChatGptSignIn() },
                useApiKey = { k ->
                    signInSheet = null
                    k.keyPreset?.let { preset ->
                        openKeyForm(com.shlok.ezer.settings.Vendors.byPreset(preset)?.presets ?: listOf(preset), preset)
                    }
                },
                dismiss = {
                    signInSheet = null
                    if (!ui.accountSignIn.running) vm.dismissAccountFailure()
                },
            ),
        )
    }
}

private val LOCAL_PRESETS = listOf("Ollama", "LM Studio")

private sealed class ModelSubPage(val depth: Int) {
    data object Main : ModelSubPage(0)
    
    data class Role(val role: ModelRole) : ModelSubPage(1)
    data object Decision : ModelSubPage(1)
    data object Compare : ModelSubPage(1)
    
    data class Providers(val level: Int) : ModelSubPage(level)
    data class Groups(val level: Int) : ModelSubPage(level)
    
    data class GroupEdit(val id: String, val level: Int) : ModelSubPage(level)
    data class AddProvider(val level: Int, val only: List<String>? = null) : ModelSubPage(level)
    data class Detail(val id: String, val level: Int) : ModelSubPage(level)
    data class AllModels(val id: String, val level: Int) : ModelSubPage(level)
    
    data class FallbackPick(val role: ModelRole, val slot: Int) : ModelSubPage(2)
    
    data class RolePick(val role: ModelRole, val level: Int) : ModelSubPage(level)
}

class ModelSetupActions(
    val selectPreset: (String) -> Unit = {},
    val setKind: (ProviderConfig.Kind) -> Unit = {},
    val setBaseUrl: (String) -> Unit = {},
    val setAccountId: (String) -> Unit = {},
    val setApiKey: (String) -> Unit = {},
    val setModel: (String) -> Unit = {},
    
    val setManual: (Boolean) -> Unit = {},
    val setName: (String) -> Unit = {},
    
    val setNickname: (String) -> Unit = {},
    val testAndSave: () -> Unit = {},
    
    val saveUntested: () -> Unit = {},
    val openForm: () -> Unit = {},
    val closeForm: () -> Unit = {},
    val openProvider: (String) -> Unit = {},
    /** The page of one role. */
    val openRole: (ModelRole) -> Unit = {},
    /** Straight to its list of models. */
    val pickRole: (ModelRole) -> Unit = {},
    
    val openProviders: () -> Unit = {},
    
    val openDirectory: (VendorFilter) -> Unit = {},
    
    val directory: VendorDirectoryActions? = null,
    
    val openVoiceCatalog: (() -> Unit)? = null,
    val openImage: (() -> Unit)? = null,
    
    val openVideo: (() -> Unit)? = null,
    
    val openUsage: (() -> Unit)? = null,
    
    /** Independent opt-in decision service; the three model roles remain unchanged. */
    val openDecision: (() -> Unit)? = null,
    val openCompare: (() -> Unit)? = null,
    val next: () -> Unit = {},
    
    val openSignIn: (SignInKind) -> Unit = {},
    
    val openGroups: () -> Unit = {},
    
    val openWebSearch: (() -> Unit)? = null,
)

@Composable
fun ModelSetupContent(
    ui: ModelSetupUi, onboarding: Boolean, actions: ModelSetupActions, onBack: () -> Unit,
) {
    val c = EzerTheme.colors
    val focus = LocalFocusManager.current
    LaunchedEffect(ui.showForm) { if (!ui.showForm) focus.clearFocus() }
    val onPick = actions.openRole
    val scrollState = rememberSaveable(saver = androidx.compose.foundation.ScrollState.Saver) {
        androidx.compose.foundation.ScrollState(initial = 0)
    }
    PageBackground {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).windowInsetsPadding(WindowInsets.ime)) {
            TopBar(if (onboarding) ModelSetupCopy.TITLE else ModelsCopy.TITLE, EzerIcons.Back, onBack, S.design.back)
            Column(Modifier.weight(1f).verticalScroll(scrollState).padding(horizontal = EzerTheme.rowInset)) {
                if (onboarding) {
                    PageIntro(ModelSetupCopy.LEAD)
                }
                if (onboarding) {
                    ProvidersSection(ui, actions)
                    if (ui.providers.isNotEmpty()) {
                        RolesSection(ui, onPick)
                        FooterNote(ModelSetupCopy.ONBOARDING_NOTE)
                    }
                } else {
                    ProbeNote(ui, actions)
                    GroupLabel(S.settings.modelsGroupUses)
                    RolesSection(ui, onPick, ModelRole.entries)
                    CreateAndSearchSection(actions.openImage, actions.openVideo, actions.openWebSearch)
                    GroupLabel(S.settings.modelsGroupAccounts)
                    GroupCard {
                        ListRow(EzerIcons.Key, ModelsCopy.PROVIDERS, first = true, onClick = actions.openProviders, modifier = Modifier.testTag("models-providers")) {
                            RowValue(KeyPoolCopy.providersSubtitle(ui.providers.size, ui.providers.sumOf { p -> ui.providerKeyMap[p.id]?.size ?: 0 }))
                            RowChevron()
                        }
                        actions.openUsage?.let { ListRow(EzerIcons.Chart, UsageCopy.TITLE, onClick = it) { RowChevron() } }
                    }
                    MoreModelsSection(ui, actions)
                }
                Spacer(Modifier.height(16.dp))
            }
            if (onboarding && WindowInsets.ime.getBottom(LocalDensity.current) == 0) {
                Column(Modifier.fillMaxWidth().padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, top = 8.dp, bottom = 12.dp)) {
                    ProgressDots(Onboarding.DOTS, Onboarding.dot(OnboardingStep.Model), Modifier.padding(bottom = 14.dp))
                    EzerButton(ModelSetupCopy.NEXT, actions.next, Modifier.fillMaxWidth().testTag("setup-next"), enabled = ui.canNext)
                    EzerButton(
                        S.device.phoneLater, actions.next, Modifier.fillMaxWidth().testTag("setup-later"),
                        kind = ButtonKind.Text, size = ButtonSize.Medium,
                    )
                }
            }
        }
    }
}

object ModelSetupCopy {
    val TITLE: String get() = S.settings.modelSetupTitle
    val LEAD: String get() = S.settings.modelSetupLead
    val ONBOARDING_NOTE: String get() = S.settings.modelSetupOnboardingNote
    val CANCEL: String get() = S.design.cancel
    val KIND: String get() = S.settings.modelKind
    val BASE_URL: String get() = S.settings.modelBaseUrl
    val NAME: String get() = S.settings.modelProviderName
    val NAME_HINT: String get() = S.settings.modelProviderNameHint
    const val API_KEY = "API Key"
    val KEY_OPTIONAL: String get() = S.settings.modelKeyOptional
    
    val KEY_POOL_HINT: String get() = S.settings.modelKeyPoolHint
    val KEY_INVISIBLE_REMOVED: String get() = S.settings.modelKeyInvisibleRemoved
    val KEY_ILLEGAL: String get() = S.settings.modelKeyIllegalChars
    val KEY_WEBSITE: String get() = S.settings.modelKeyWebsite
    val TEST_AND_SAVE: String get() = S.settings.modelTestSave
    val TESTING: String get() = S.settings.modelTesting
    val PICK_MAIN: String get() = S.settings.modelPickMain
    val SELF_HOSTED_NOTE: String get() = S.settings.modelSelfHostedNote
    val MODEL_NAME: String get() = S.settings.modelManualName
    val MANUAL_ON: String get() = S.settings.modelManualOn
    val MANUAL_OFF: String get() = S.settings.modelManualOff
    val SAVE_UNTESTED: String get() = S.settings.modelSaveUntested
    val SAVE_UNTESTED_TITLE: String get() = S.settings.modelSaveUntestedTitle
    val SAVE_UNTESTED_BODY: String get() = S.settings.modelSaveUntestedBody
    val SAVE_UNTESTED_CONFIRM: String get() = S.settings.modelSaveUntestedConfirm

    
    fun modelExample(kind: ProviderConfig.Kind): String = (when (kind) {
            ProviderConfig.Kind.Gemini -> S.settings.modelExampleGemini
            ProviderConfig.Kind.Anthropic -> S.settings.modelExampleAnthropic
            ProviderConfig.Kind.OpenAiResponses, ProviderConfig.Kind.ChatGpt -> S.settings.modelExampleOpenai
            ProviderConfig.Kind.Xai -> S.settings.modelExampleGrok
            ProviderConfig.Kind.OpenAiCompat -> S.settings.modelExampleCompat
        })

    
    fun presetSuggestion(f: AddForm): String {
        val preset = f.suggestedPreset ?: return ""
        val match = S.settings.modelPresetMatch(provider = preset.label)
        return if (!f.presetKindMismatch) match
        else match + S.settings.sentenceSep + S.settings.modelPresetKindMismatch(provider = preset.label, theirs = ModelsCopy.kindLabel(preset.kind), yours = ModelsCopy.kindLabel(f.kind))
    }

    fun usePreset(label: String) = S.settings.modelUsePreset(provider = label)
    val NEXT: String get() = S.settings.next

    fun failed(reason: String) = S.settings.modelFailed(reason = reason)

    
    fun tags(o: ModelOption, forVision: Boolean = false): List<Pair<String, Boolean>> = buildList {
        val caps = o.capabilities
        val visionKnown = o.visionKnown || o.visionByUser != null
        if (o.typed) add(S.settings.capTyped to false)
        if (forVision) {
            add((if (visionKnown) S.settings.capVision else S.settings.capVisionUnconfirmed) to false)
        } else {
            when {
                !caps.toolCalls -> add(S.settings.capNoTools to false)
                o.toolCallsKnown -> add(S.settings.capTools to true)
                else -> add(S.settings.capToolsUnconfirmed to false)
            }
            if (caps.vision && visionKnown) add(S.settings.capVision to false)
        }
        if (caps.reasoning) add(S.settings.capReasoning to false)
        if (o.contextKnown) add(ModelOptions.contextLabel(caps.contextTokens) to false)
    }
}
