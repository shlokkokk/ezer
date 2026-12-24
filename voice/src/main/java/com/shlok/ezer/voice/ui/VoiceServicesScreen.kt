package com.shlok.ezer.voice.ui

import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.voice.ondevice.OnDeviceCatalog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import com.shlok.ezer.ui.components.EzerTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.voice.AsrLanguage
import com.shlok.ezer.voice.model.VoiceListRefresh
import com.shlok.ezer.voice.model.VoiceModelLists
import com.shlok.ezer.voice.model.VoiceModelOrigin
import com.shlok.ezer.voice.model.VoiceModelRefresher
import kotlinx.coroutines.launch
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.VoiceSettings
import com.shlok.ezer.settings.providerLabel
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.PageIntro
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.InputRow
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.PillTone
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.SegmentedControl
import com.shlok.ezer.ui.components.StatusPill
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.voice.model.ProviderVoiceOffers
import com.shlok.ezer.voice.model.SttSelection
import com.shlok.ezer.voice.model.SttSelectionController
import com.shlok.ezer.voice.model.TtsSelectionController
import com.shlok.ezer.voice.model.VoiceAccount
import com.shlok.ezer.voice.model.VoiceAccountManager
import com.shlok.ezer.voice.model.VoiceCapability
import com.shlok.ezer.voice.model.VoiceCatalogSnapshot
import com.shlok.ezer.voice.model.VoiceModelEnvironment
import com.shlok.ezer.voice.model.VoiceModelError
import com.shlok.ezer.voice.model.VoiceModelRef
import com.shlok.ezer.voice.model.VoicePreset
import com.shlok.ezer.voice.model.VoicePresetPlan
import com.shlok.ezer.voice.model.VoicePresets
import com.shlok.ezer.voice.model.VoiceService
import com.shlok.ezer.voice.model.VoiceModel
import com.shlok.ezer.voice.model.VoiceVendor
import com.shlok.ezer.voice.model.VoiceVendors
import com.shlok.ezer.ui.components.Page
import com.shlok.ezer.ui.components.NavSlide
import com.shlok.ezer.ui.components.rememberPageStates
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.voiceEngine

private enum class PresetKind { Compatible, SelfHosted }

private sealed interface VoiceServicePage {
    val depth: Int
    val key: String
    data object Home : VoiceServicePage { override val depth = 0; override val key = "list" }
    data class Detail(val serviceId: String) : VoiceServicePage { override val depth = 1; override val key = "detail:$serviceId" }
    data class Vendor(val vendorId: String, val fromDetail: Boolean) : VoiceServicePage {
        override val depth = if (fromDetail) 2 else 1
        override val key = "vendor:$vendorId"
    }
    data class Preset(val kind: PresetKind) : VoiceServicePage { override val depth = 1; override val key = "preset:${kind.name}" }
    data class Result(val refs: List<VoiceModelRef>) : VoiceServicePage { override val depth = 2; override val key = "result" }
}

@Composable
fun VoiceServicesScreen(store: ProviderStore, onBack: () -> Unit, onOpenCustom: () -> Unit) {
    val context = LocalContext.current
    val voiceModels = remember { VoiceModelEnvironment.get(context) }
    val viewModel = rememberVoiceCatalogViewModel(voiceModels)
    val snapshot by voiceModels.catalog.state.collectAsStateWithLifecycle()
    val providers by store.providers.collectAsStateWithLifecycle()
    var vendorForm by rememberSaveable { mutableStateOf<String?>(null) }
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    var preset by rememberSaveable { mutableStateOf<PresetKind?>(null) }
    var saved by rememberSaveable { mutableStateOf<List<String>?>(null) }
    val results = saved?.mapNotNull(::decodeRef)
    val back: () -> Unit = {
        when {
            results != null -> { saved = null; preset = null; vendorForm = null }
            preset != null -> preset = null
            vendorForm != null -> vendorForm = null
            detail != null -> detail = null
            else -> onBack()
        }
    }
    fun apply(plan: VoicePresetPlan) {
        val manager = VoiceAccountManager(voiceModels.catalog, requireNotNull(voiceModels.credentialStore))
        saved = VoicePresets.apply(manager, voiceModels.catalog, plan).map(::encodeRef)
        listedThisRun.remove(plan.service.id)
    }
    BackHandler(enabled = vendorForm != null || detail != null || preset != null || results != null) { back() }
    val pageStates = rememberPageStates()
    val currentPage: VoiceServicePage = when {
        results != null -> VoiceServicePage.Result(results)
        preset != null -> VoiceServicePage.Preset(requireNotNull(preset))
        vendorForm != null -> VoiceServicePage.Vendor(requireNotNull(vendorForm), fromDetail = detail != null)
        detail != null -> VoiceServicePage.Detail(requireNotNull(detail))
        else -> VoiceServicePage.Home
    }
    NavSlide(currentPage, depth = { it.depth }, states = pageStates, pageKey = { it.key }) { page ->
        when (page) {
            is VoiceServicePage.Result -> PresetResult(snapshot, page.refs, viewModel, voiceModels, onDone = {
                detail = page.refs.firstOrNull()?.serviceId ?: detail
                saved = null; preset = null; vendorForm = null
            })
            is VoiceServicePage.Preset -> PresetForm(page.kind, back, ::apply)
            is VoiceServicePage.Vendor -> VoiceVendors.byId(page.vendorId)?.let { VendorForm(it, back, ::apply) } ?: back()
            is VoiceServicePage.Detail -> {
                val service = snapshot.services.firstOrNull { it.id == page.serviceId }
                if (service == null) { if (detail == page.serviceId) back() }
                else {
                    val resources = androidx.compose.ui.platform.LocalResources.current
                    VendorDetail(snapshot, service, voiceModels, back,
                        onChangeKey = VoiceVendors.forService(service.id)?.takeIf { it.builds(service.id) }?.let { vendor -> { vendorForm = vendor.id } } ?: onOpenCustom,
                        onDelete = {
                            viewModel.deleteService(service.id) { deleted ->
                                if (deleted) {
                                    context.showNotice(S.voiceEngine.serviceDeleted(service = service.name))
                                    back()
                                }
                            }
                        },
                        onTest = { saved = listOf(encodeRef(it)) })
                }
            }
            VoiceServicePage.Home -> ServiceList(
                snapshot, providers, back,
                onVendor = { vendorForm = it.id }, onService = { detail = it }, onPreset = { preset = it }, onOpenCustom = onOpenCustom,
            )
        }
    }
}

private fun encodeRef(ref: VoiceModelRef) = listOf(ref.serviceId, ref.modelId, ref.capability.name).joinToString("\u0001")
private fun decodeRef(text: String): VoiceModelRef? = text.split("\u0001").takeIf { it.size == 3 }?.let { (s, m, c) ->
    runCatching { VoiceModelRef(s, m, VoiceCapability.valueOf(c)) }.getOrNull()
}

@Composable
private fun capabilityLine(caps: Collection<VoiceCapability>): String = VoiceCapability.entries.filter { it in caps }.map {
    (when (it) {
            VoiceCapability.STT -> S.voiceEngine.capStt
            VoiceCapability.TTS -> S.voiceEngine.capTts
            VoiceCapability.REALTIME -> S.voiceEngine.capRealtime
        })
}.joinToString(" · ")

/** "Listen 2 · Speak 1 · Realtime 1": how many models of each kind, leaving out kinds with none. */
@Composable
private fun modelCountLine(models: List<VoiceModel>): String = VoiceCapability.entries.mapNotNull { cap ->
    val n = models.count { (cap in it.capabilities) }
    if (n == 0) null else (when (cap) {
            VoiceCapability.STT -> S.voiceEngine.vendorCapStt(count = n)
            VoiceCapability.TTS -> S.voiceEngine.vendorCapTts(count = n)
            VoiceCapability.REALTIME -> S.voiceEngine.vendorCapRt(count = n)
        })
}.joinToString(" · ")

@Composable
private fun ServiceList(
    snapshot: VoiceCatalogSnapshot, providers: List<Provider>, onBack: () -> Unit,
    onVendor: (VoiceVendor) -> Unit, onService: (String) -> Unit, onPreset: (PresetKind) -> Unit, onOpenCustom: () -> Unit,
) {
    val c = EzerTheme.colors
    val own = snapshot.services.filter {
        it.account !is VoiceAccount.ExistingProvider && it.id != SttSelectionController.SYSTEM_STT_SERVICE.id &&
            it.id != TtsSelectionController.SYSTEM_TTS_REF.serviceId && it.id != OnDeviceCatalog.SERVICE_ID
    }
    val unconnected = VoiceVendors.all.filter { vendor -> own.none { vendor.owns(it.id) } }
    Page(S.voiceEngine.hubServices, onBack) {
        PageIntro(S.voiceEngine.vendorsLead)
        GroupLabel(S.voiceEngine.vendorsConnected)
        GroupCard {
            ListRow(
                EzerIcons.Mic, S.voiceEngine.sourceDevice,
                capabilityLine(setOf(VoiceCapability.STT, VoiceCapability.TTS)), first = true,
            ) { StatusPill(S.voiceEngine.servicesBuiltin, PillTone.Neutral) }
            own.forEach { service ->
                val models = snapshot.models.filter { it.serviceId == service.id }
                ListRow(EzerIcons.Key, service.name, modelCountLine(models), onClick = { onService(service.id) },
                    modifier = Modifier.testTag("voice-service-${service.id}")) { RowChevron() }
            }
        }
        if (providers.isNotEmpty()) {
            GroupLabel(S.voiceEngine.servicesFromChat)
            GroupCard {
                providers.forEachIndexed { index, provider ->
                    val inCatalog = snapshot.models.filter { it.serviceId == ProviderVoiceOffers.serviceId(provider.id) }
                    val caps = (ProviderVoiceOffers.offers(provider) + inCatalog).flatMap { it.capabilities }.toSet()
                    ListRow(
                        EzerIcons.Key, providerLabel(provider),
                        if (caps.isEmpty()) S.voiceEngine.servicesNoVoice else capabilityLine(caps),
                        first = index == 0,
                    ) { if (caps.isNotEmpty()) StatusPill(S.voiceEngine.servicesAuto, PillTone.Neutral) }
                }
            }
        }
        if (unconnected.isNotEmpty()) {
            GroupLabel(S.voiceEngine.vendorsBuiltin)
            GroupCard {
                unconnected.forEachIndexed { index, vendor ->
                    ListRow(EzerIcons.Plus, vendor.name, modelCountLine(vendor.preview), first = index == 0,
                        onClick = { onVendor(vendor) }, modifier = Modifier.testTag("vendor-${vendor.id}")) { RowChevron() }
                }
            }
        }
        GroupLabel(S.voiceEngine.addAdvanced)
        GroupCard(note = S.voiceEngine.servicesFooter) {
            ListRow(EzerIcons.Key, S.voiceEngine.presetCompat, subtitle = S.voiceEngine.presetCompatSub, first = true,
                onClick = { onPreset(PresetKind.Compatible) }, modifier = Modifier.testTag("preset-compat")) { RowChevron() }
            ListRow(EzerIcons.Key, S.voiceEngine.presetSelfhosted, subtitle = S.voiceEngine.presetSelfhostedSub,
                onClick = { onPreset(PresetKind.SelfHosted) }, modifier = Modifier.testTag("preset-selfhosted")) { RowChevron() }
            ListRow(null, S.voiceEngine.addCustom,
                onClick = onOpenCustom, modifier = Modifier.testTag("voice-service-add")) { RowChevron() }
        }
    }
}

/** Services whose list was fetched this run; the page fetches on first open, the refresh button any time after. */
private val listedThisRun = mutableSetOf<String>()

private sealed interface ListUi {
    data object Idle : ListUi
    data object Running : ListUi
    data class Result(val outcome: VoiceListRefresh) : ListUi
}

@Composable
private fun VendorDetail(
    snapshot: VoiceCatalogSnapshot, service: VoiceService, voiceModels: VoiceModelEnvironment,
    onBack: () -> Unit, onChangeKey: () -> Unit, onDelete: () -> Unit, onTest: (VoiceModelRef) -> Unit,
) {
    val c = EzerTheme.colors
    var confirmDelete by rememberSaveable(service.id) { mutableStateOf(false) }
    val models = snapshot.models.filter { it.serviceId == service.id }
    val vendor = VoiceVendors.forService(service.id)
    val refresher = remember { VoiceModelRefresher(voiceModels.catalog, voiceModels.accountResolver) }
    val scope = rememberCoroutineScope()
    var list by remember(service.id) { mutableStateOf<ListUi>(ListUi.Idle) }
    var adding by remember(service.id) { mutableStateOf<VoiceCapability?>(null) }
    val open = remember(service.id) { mutableStateMapOf<VoiceCapability, Boolean>() }
    fun refresh() {
        if (list == ListUi.Running) return
        list = ListUi.Running
        scope.launch { list = ListUi.Result(refresher.refresh(service.id)) }
    }
    LaunchedEffect(service.id) {
        if (vendor?.lister != null && listedThisRun.add(service.id)) refresh()
    }
    Page(service.name, onBack) {
        val listFailed = (list as? ListUi.Result)?.outcome is VoiceListRefresh.Failed
        GroupCard(Modifier.padding(top = 8.dp), note = if (listFailed) S.voiceEngine.listFailedNote else null) {
            ListRow(EzerIcons.Key, service.name, S.voiceEngine.vendorKeySaved, first = true) {
                EzerButton(S.voiceEngine.vendorChangeKey, onClick = onChangeKey,
                    kind = ButtonKind.Secondary, size = ButtonSize.Small, modifier = Modifier.testTag("vendor-change-key"))
            }
            val status = if (vendor?.lister == null) S.voiceEngine.listNone else when (val state = list) {
                ListUi.Idle -> S.voiceEngine.listIdle
                ListUi.Running -> S.voiceEngine.listRunning
                is ListUi.Result -> when (val r = state.outcome) {
                    VoiceListRefresh.NoList -> S.voiceEngine.listNone
                    is VoiceListRefresh.Done -> if (r.voices > 0) S.voiceEngine.listDoneVoices(models = r.models, voices = r.voices)
                        else S.voiceEngine.listDone(models = r.models)
                    is VoiceListRefresh.Failed -> S.voiceEngine.listFailed(detail = r.error.detail)
                }
            }
            ListRow(EzerIcons.Refresh, S.voiceEngine.listTitle, status,
                modifier = Modifier.testTag("vendor-list-status")) {
                if (vendor?.lister != null) EzerButton(
                    S.voiceEngine.listRefresh, onClick = ::refresh,
                    kind = ButtonKind.Tonal, size = ButtonSize.Small, enabled = list != ListUi.Running,
                    modifier = Modifier.testTag("vendor-list-refresh"),
                )
            }
        }
        GroupCard {
            ListRow(
                EzerIcons.Trash, S.voiceEngine.serviceDeleteTitle,
                first = true, titleColor = c.bad, tone = TileTone.Bad,
                onClick = { confirmDelete = true },
                modifier = Modifier.testTag("vendor-delete-service"),
            )
        }
        val templated = VoiceModelLists.templated(models)
        VoiceCapability.entries.forEach { cap ->
            val all = models.filter { (cap in it.capabilities) }
            if (all.isEmpty() && cap !in templated) return@forEach
            val known = all.filterNot { it.guessed }
            val others = all.filter { it.guessed }
            GroupLabel(when (cap) {
                    VoiceCapability.STT -> S.voiceEngine.vendorSttModels(count = known.size)
                    VoiceCapability.TTS -> S.voiceEngine.vendorTtsModels(count = known.size)
                    VoiceCapability.REALTIME -> S.voiceEngine.vendorRtModels(count = known.size)
                })
            GroupCard {
                known.forEachIndexed { index, model -> VendorModelRow(snapshot, model, cap, index == 0, voiceModels, onTest) }
                if (others.isNotEmpty()) {
                    val expanded = open[cap] == true
                    ListRow(
                        null, S.voiceEngine.otherModels(count = others.size), note = S.voiceEngine.otherModelsSub,
                        first = known.isEmpty(), onClick = { open[cap] = !expanded },
                        modifier = Modifier.testTag("vendor-others-${cap.name.lowercase()}"),
                    ) { Icon(if (expanded) EzerIcons.Up else EzerIcons.Down, null, tint = c.ink3) }
                    if (expanded) others.forEach { model -> VendorModelRow(snapshot, model, cap, false, voiceModels, onTest) }
                }
                if (cap in templated) ListRow(
                    EzerIcons.Plus, S.voiceEngine.addModelId, first = all.isEmpty(),
                    titleColor = c.ink, onClick = { adding = cap },
                    modifier = Modifier.testTag("vendor-add-${cap.name.lowercase()}"),
                )
            }
        }
    }
    if (confirmDelete) {
        EzerDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(S.voiceEngine.serviceDeleteTitle) },
            text = { Text(S.voiceEngine.serviceDeleteMessage(service = service.name, count = models.size)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete()
                }, modifier = Modifier.testTag("vendor-delete-service-confirm")) {
                    Text(S.voiceEngine.serviceDeleteConfirm, color = c.bad)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { confirmDelete = false },
                    modifier = Modifier.testTag("vendor-delete-service-cancel"),
                ) {
                    Text(S.voiceEngine.serviceDeleteCancel)
                }
            },
        )
    }
    adding?.let { cap ->
        TextEntryDialog(
            title = S.voiceEngine.addModelId, label = S.voiceEngine.modelId,
            onDismiss = { adding = null },
            onConfirm = { id ->
                adding = null
                refresher.addManual(service.id, id, cap)?.let(onTest)
            },
            tag = "vendor-add-input",
        )
    }
}

/** One model under one capability: in use, or a button that makes it the one. */
@Composable
private fun VendorModelRow(
    snapshot: VoiceCatalogSnapshot, model: VoiceModel, cap: VoiceCapability, first: Boolean,
    voiceModels: VoiceModelEnvironment, onTest: (VoiceModelRef) -> Unit,
) {
    val ref = VoiceModelRef(model.serviceId, model.id, cap)
    val voiceSettings = VoiceSettings.get(LocalContext.current)
    val inUse = when (cap) {
        VoiceCapability.STT -> snapshot.selections.stt == SttSelection.Model(ref)
        VoiceCapability.TTS -> snapshot.selections.tts == ref
        VoiceCapability.REALTIME -> snapshot.selections.realtime == ref
    }
    ListRow(null, voiceModelDisplayName(model), model.id.takeIf { it != voiceModelDisplayName(model) }, first = first) {
        if (inUse) StatusPill(S.voiceEngine.resultInUse, PillTone.Accent)
        else EzerButton(
            when (cap) {
                    VoiceCapability.STT -> S.voiceEngine.vendorSetStt
                    VoiceCapability.TTS -> S.voiceEngine.vendorSetTts
                    VoiceCapability.REALTIME -> S.voiceEngine.vendorSetRt
                },
            onClick = {
                when (cap) {
                    VoiceCapability.STT -> voiceModels.stt.select(ref)
                    VoiceCapability.TTS -> selectReadAloud(voiceModels, voiceSettings, ref)
                    VoiceCapability.REALTIME -> voiceModels.realtime.select(ref)
                }
                if (model.origin != VoiceModelOrigin.Builtin) onTest(ref)
            },
            kind = ButtonKind.Tonal, size = ButtonSize.Small,
            modifier = Modifier.testTag("vendor-use-${cap.name.lowercase()}-${model.id}"),
        )
    }
}

/** A one-line text prompt: a model id, a voice id. */
@Composable
internal fun TextEntryDialog(title: String, label: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit, tag: String) {
    var text by rememberSaveable { mutableStateOf("") }
    EzerDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            EzerTextField(
                text, { text = it }, Modifier.fillMaxWidth().testTag(tag),
                singleLine = true, label = { Text(label) },
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text.trim()) }, enabled = text.isNotBlank(), modifier = Modifier.testTag("$tag-ok")) {
                Text(S.voiceEngine.add)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(S.design.cancel) } },
    )
}

@Composable
private fun vendorFieldLabel(key: String): String = when (key) {
    VoiceVendors.F_API_KEY -> S.voiceEngine.fieldApiKey
    VoiceVendors.F_APP_ID -> S.voiceEngine.fieldAppId
    VoiceVendors.F_ACCESS_TOKEN -> S.voiceEngine.fieldAccessToken
    VoiceVendors.F_SECRET_ID -> S.voiceEngine.fieldSecretId
    VoiceVendors.F_SECRET_KEY -> S.voiceEngine.fieldSecretKey
    VoiceVendors.F_API_SECRET -> S.voiceEngine.fieldApiSecret
    VoiceVendors.F_REGION -> S.voiceEngine.fieldRegion
    VoiceVendors.F_WORKSPACE -> S.voiceEngine.bailianWorkspace
    else -> key
}

@Composable
private fun regionLabel(choice: String): String = when (choice) {
    VoiceVendors.REGION_SINGAPORE -> S.voiceEngine.regionSingapore
    VoiceVendors.REGION_INTL -> S.voiceEngine.regionIntl
    else -> choice
}

/** Only the fields this vendor asks for; no model to pick, every model it has is added. */
@Composable
private fun VendorForm(vendor: VoiceVendor, onBack: () -> Unit, onSave: (VoicePresetPlan) -> Unit) {
    val c = EzerTheme.colors
    val values = rememberSaveable(vendor.id, saver = mapSaver(
        save = { typed -> typed.toMap() - vendor.fields.filter { it.secret }.map { it.key }.toSet() },
        restore = { saved -> mutableStateMapOf<String, String>().apply { saved.forEach { (k, v) -> put(k, v as String) } } },
    )) { mutableStateMapOf<String, String>().apply { vendor.fields.forEach { f -> f.choices.firstOrNull()?.let { put(f.key, it) } } } }
    var error by remember { mutableStateOf<String?>(null) }
    val optional = S.voiceEngine.fieldOptional
    Page(vendor.name, onBack) {
        Text(modelCountLine(vendor.preview), Modifier.padding(top = 4.dp, bottom = 12.dp), style = EzerType.Body, color = c.ink2)
        GroupLabel(S.voiceEngine.vendorFields)
        val text = vendor.fields.filter { it.choices.isEmpty() }
        GroupCard {
            text.forEachIndexed { index, field ->
                InputRow(
                    vendorFieldLabel(field.key), values[field.key].orEmpty(), { values[field.key] = it },
                    if (field.optional) optional else if (field.key == VoiceVendors.F_REGION) "eastasia" else "",
                    first = index == 0, secret = field.secret, labelWidth = 104.dp,
                    modifier = Modifier.testTag("vendor-field-${field.key}"),
                )
            }
        }
        vendor.fields.filter { it.choices.isNotEmpty() }.forEach { field ->
            GroupLabel(vendorFieldLabel(field.key))
            SegmentedControl(
                field.choices.map { regionLabel(it) }, field.choices.indexOf(values[field.key]).coerceAtLeast(0),
                { values[field.key] = field.choices[it] }, Modifier.padding(bottom = 12.dp),
            )
        }
        error?.let { Text(it, Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 4.dp), style = EzerType.Hint, color = c.bad) }
        EzerButton(
            S.voiceEngine.saveAndTest,
            onClick = {
                try {
                    onSave(vendor.plan(values.toMap()))
                } catch (e: VoiceModelError) {
                    error = e.detail
                } catch (e: Exception) {
                    error = VoiceModelError.from(e).detail
                }
            },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("vendor-save"),
        )
        FooterNote(S.voiceEngine.vendorFormNote, Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun PresetForm(kind: PresetKind, onBack: () -> Unit, onSave: (VoicePresetPlan) -> Unit) {
    val c = EzerTheme.colors
    var apiKey by remember { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var url by rememberSaveable { mutableStateOf("") }
    var sttModel by rememberSaveable { mutableStateOf("") }
    var ttsModel by rememberSaveable { mutableStateOf("") }
    var rtModel by rememberSaveable { mutableStateOf("") }
    var ttsVoice by rememberSaveable { mutableStateOf("") }
    var rtVoice by rememberSaveable { mutableStateOf("") }
    var language by rememberSaveable { mutableStateOf(AsrLanguage.Auto.code) }
    var error by remember { mutableStateOf<String?>(null) }
    val title = (when (kind) {
            PresetKind.Compatible -> S.voiceEngine.presetCompat
            PresetKind.SelfHosted -> S.voiceEngine.presetSelfhosted
        })
    val optional = S.voiceEngine.fieldOptional
    Page(title, onBack) {
        PageIntro(
            when (kind) {
                    PresetKind.Compatible -> S.voiceEngine.compatLead
                    PresetKind.SelfHosted -> S.voiceEngine.selfhostedLead
                },
        )
        when (kind) {
            PresetKind.Compatible -> {
                GroupCard {
                    InputRow(S.voiceEngine.fieldUrl, url, { url = it }, "https://…/v1", first = true, keyboard = KeyboardType.Uri)
                    InputRow(S.voiceEngine.fieldApiKey, apiKey, { apiKey = it }, "sk-…", secret = true)
                    InputRow(S.voiceEngine.fieldName, name, { name = it }, optional)
                }
                val modelLabel = S.voiceEngine.modelId
                val voiceLabel = S.voiceEngine.voice
                GroupLabel(S.voiceEngine.capStt)
                GroupCard {
                    InputRow(modelLabel, sttModel, { sttModel = it }, "gpt-transcribe", first = true, modifier = Modifier.testTag("preset-stt-model"))
                }
                GroupLabel(S.voiceEngine.capTts)
                GroupCard {
                    InputRow(modelLabel, ttsModel, { ttsModel = it }, "tts-1", first = true, modifier = Modifier.testTag("preset-tts-model"))
                    InputRow(voiceLabel, ttsVoice, { ttsVoice = it }, "alloy", modifier = Modifier.testTag("preset-tts-voice"))
                }
                GroupLabel(S.voiceEngine.capRealtime)
                GroupCard(note = S.voiceEngine.compatModelsNote) {
                    InputRow(modelLabel, rtModel, { rtModel = it }, "gpt-realtime-2.1", first = true, modifier = Modifier.testTag("preset-rt-model"))
                    InputRow(voiceLabel, rtVoice, { rtVoice = it }, optional, modifier = Modifier.testTag("preset-rt-voice"))
                }
            }
            PresetKind.SelfHosted -> {
                GroupCard {
                    InputRow(
                        S.voiceEngine.fieldUrl,
                        url,
                        { url = it },
                        S.voiceEngine.speechFunasrEnterAddress,
                        first = true,
                        keyboard = KeyboardType.Uri,
                        onClear = { url = "" },
                        clearDescription = S.design.clear,
                    )
                    AsrLanguageRow(AsrLanguage.of(language), { language = it.code })
                }
            }
        }
        error?.let { Text(it, Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 4.dp), style = EzerType.Hint, color = c.bad) }
        EzerButton(
            S.voiceEngine.saveAndTest,
            onClick = {
                val preset = when (kind) {
                    PresetKind.Compatible -> VoicePreset.OpenAiCompatible(name, url, apiKey, sttModel, ttsModel, rtModel, ttsVoice, rtVoice)
                    PresetKind.SelfHosted -> VoicePreset.SelfHostedStt(url, AsrLanguage.of(language))
                }
                try {
                    onSave(VoicePresets.plan(preset))
                } catch (e: VoiceModelError) {
                    error = e.detail
                } catch (e: Exception) {
                    error = VoiceModelError.from(e).detail
                }
            },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("preset-save"),
        )
        FooterNote(S.voiceEngine.presetCredNote, Modifier.padding(top = 8.dp))
    }
}

/** After saving: each new capability with its own test and a button to start using it right here. */
@Composable
private fun PresetResult(
    snapshot: VoiceCatalogSnapshot, refs: List<VoiceModelRef>, viewModel: VoiceCatalogViewModel,
    voiceModels: VoiceModelEnvironment, onDone: () -> Unit,
) {
    val c = EzerTheme.colors
    val probes by viewModel.probes.collectAsStateWithLifecycle()
    val transcripts by viewModel.transcripts.collectAsStateWithLifecycle()
    val voiceSettings = VoiceSettings.get(LocalContext.current)
    val sample = S.voiceEngine.trySample
    Page(S.voiceEngine.resultTitle, onDone) {
        PageIntro(S.voiceEngine.resultLead)
        GroupCard {
            refs.forEachIndexed { index, ref ->
                val model = snapshot.modelOf(ref) ?: return@forEachIndexed
                val fp = viewModel.probeFingerprint(ref)
                val probe = fp?.let { probes[it] } ?: VoiceProbeUi.Idle
                val transcript = fp?.let { transcripts[it] }.orEmpty()
                val inUse = when (ref.capability) {
                    VoiceCapability.STT -> snapshot.selections.stt == SttSelection.Model(ref)
                    VoiceCapability.TTS -> snapshot.selections.tts == ref
                    VoiceCapability.REALTIME -> snapshot.selections.realtime == ref
                }
                ListRow(null, voiceModelDisplayName(model), capabilityLine(setOf(ref.capability)), first = index == 0) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (probe is VoiceProbeUi.Listening && probe.canFinish && !probe.converting) {
                            EzerButton(
                                S.voiceEngine.resultDone,
                                onClick = { viewModel.finishStt(ref) },
                                kind = ButtonKind.Primary,
                                size = ButtonSize.Small,
                            )
                        }
                        EzerButton(
                            if (probe.isActive) S.design.chatAudioStop
                                else when (ref.capability) {
                                    VoiceCapability.STT -> S.voiceEngine.tryStt
                                    VoiceCapability.TTS -> S.voiceEngine.tryTts
                                    VoiceCapability.REALTIME -> S.voiceEngine.tryRealtime
                                },
                            onClick = {
                                if (probe.isActive) {
                                    viewModel.stopProbe(ref)
                                } else {
                                    when (ref.capability) {
                                        VoiceCapability.STT -> viewModel.verifyStt(ref)
                                        VoiceCapability.TTS -> viewModel.verifyTts(ref, com.shlok.ezer.core.model.TtsRequest(sample))
                                        VoiceCapability.REALTIME -> viewModel.verifyRealtime(ref)
                                    }
                                }
                            },
                            kind = if (probe.isActive) ButtonKind.Secondary else ButtonKind.Tonal,
                            size = ButtonSize.Small,
                        )
                    }
                }
                if (probe is VoiceProbeUi.Listening && !probe.converting) {
                    androidx.compose.foundation.layout.Box(Modifier.padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, bottom = 6.dp)) {
                        VoiceWave(probe.level, flat = false, reduceMotion = EzerTheme.reduceMotion, color = c.accent)
                    }
                }
                Row(Modifier.fillMaxWidth().padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val line = when (probe) {
                        VoiceProbeUi.Idle -> null
                        VoiceProbeUi.Running -> S.voiceEngine.catalogTesting
                        is VoiceProbeUi.Listening -> if (probe.converting) S.voiceEngine.catalogTesting else probe.transcript.ifBlank { S.voiceEngine.catalogListening }
                        VoiceProbeUi.Playing -> S.voiceEngine.playing
                        is VoiceProbeUi.Failed -> voiceErrorText(probe.error)
                        VoiceProbeUi.Verified -> if (transcript.isNotBlank()) "${S.voiceEngine.catalogVerified} · “$transcript”"
                        else S.voiceEngine.catalogVerified
                    }
                    Text(
                        line.orEmpty(), Modifier.weight(1f).padding(top = 6.dp), style = EzerType.Hint,
                        color = if (probe is VoiceProbeUi.Failed) c.bad else if (probe == VoiceProbeUi.Verified) c.ok else c.ink3,
                    )
                    EzerButton(
                        if (inUse) S.voiceEngine.resultInUse
                            else when (ref.capability) {
                                VoiceCapability.STT -> S.voiceEngine.useForStt
                                VoiceCapability.TTS -> S.voiceEngine.useForTts
                                VoiceCapability.REALTIME -> S.voiceEngine.useForRealtime
                            },
                        onClick = {
                            when (ref.capability) {
                                VoiceCapability.STT -> voiceModels.stt.select(ref)
                                VoiceCapability.TTS -> selectReadAloud(voiceModels, voiceSettings, ref)
                                VoiceCapability.REALTIME -> voiceModels.realtime.select(ref)
                            }
                        },
                        kind = ButtonKind.Secondary, size = ButtonSize.Small, enabled = !inUse,
                        modifier = Modifier.testTag("use-${ref.capability.name.lowercase()}"),
                    )
                }
            }
        }
        EzerButton(S.voiceEngine.resultDone, onClick = onDone, kind = ButtonKind.Secondary,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
    }
}
