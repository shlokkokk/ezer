package com.shlok.ezer.voice.ui

import com.shlok.ezer.ui.components.nameWhenEmpty
import androidx.compose.foundation.background
import com.shlok.ezer.ui.components.EzerSheet
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.voice.ondevice.OnDeviceCatalog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.TtsRequest
import com.shlok.ezer.voice.VoicePlayer
import com.shlok.ezer.voice.model.RealtimeBinding
import com.shlok.ezer.voice.model.RealtimeProtocol
import com.shlok.ezer.voice.model.SttBinding
import com.shlok.ezer.voice.model.SttProtocol
import com.shlok.ezer.voice.model.SttSelectionController
import com.shlok.ezer.voice.model.TtsBinding
import com.shlok.ezer.voice.model.TtsProtocol
import com.shlok.ezer.voice.model.TtsSelectionController
import com.shlok.ezer.voice.model.VoiceAccount
import com.shlok.ezer.voice.model.VoiceAccountManager
import com.shlok.ezer.voice.model.VoiceCapability
import com.shlok.ezer.voice.model.VoiceCatalogSnapshot
import com.shlok.ezer.voice.model.VoiceCredentialStore
import com.shlok.ezer.voice.model.VoiceCredentials
import com.shlok.ezer.voice.model.VoiceModel
import com.shlok.ezer.voice.model.VoiceModelEnvironment
import com.shlok.ezer.voice.model.VoiceModelProbe
import com.shlok.ezer.voice.model.VoiceModelRef
import com.shlok.ezer.voice.model.VoiceService
import com.shlok.ezer.voice.model.VoiceVerification
import com.shlok.ezer.voice.model.adapters.SttHooks
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.PageIntro
import com.shlok.ezer.ui.components.PillTone
import com.shlok.ezer.ui.components.SecretToggle
import com.shlok.ezer.ui.components.SelectChip
import com.shlok.ezer.ui.components.StatusPill
import com.shlok.ezer.ui.components.SubPage
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.launch
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.voiceEngine

/** Resource id for a built-in system model's localized name, or null for user-defined models. */
internal fun systemModelDisplayName(model: VoiceModel): String? = when {
    model.serviceId == SttSelectionController.SYSTEM_STT_MODEL.serviceId &&
        model.id == SttSelectionController.SYSTEM_STT_MODEL.id -> S.voiceEngine.catalogSystemSttName
    model.serviceId == TtsSelectionController.SYSTEM_TTS_MODEL.serviceId &&
        model.id == TtsSelectionController.SYSTEM_TTS_MODEL.id -> S.voiceEngine.catalogSystemTtsName
    else -> null
}

/** Display name for a catalog model; the built-in system models render a localized resource. */
@Composable
fun voiceModelDisplayName(model: VoiceModel): String =
    systemModelDisplayName(model) ?: model.displayName

@Composable
fun VoiceCatalogScreen(voiceModels: VoiceModelEnvironment, onBack: () -> Unit) {
    val viewModel = rememberVoiceCatalogViewModel(voiceModels)
    VoiceCatalogContent(viewModel, onBack)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VoiceCatalogContent(viewModel: VoiceCatalogViewModel, onBack: () -> Unit) {
    val snapshot by viewModel.snapshot.collectAsStateWithLifecycle()
    val probes by viewModel.probes.collectAsStateWithLifecycle()
    val transcripts by viewModel.transcripts.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var sheetOpen by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<VoiceModel?>(null) }
    var deleting by remember { mutableStateOf<VoiceModel?>(null) }
    var confirmingRepair by remember { mutableStateOf(false) }

    SubPage(S.voiceEngine.catalogTitle, onBack) {
        PageIntro(S.voiceEngine.catalogSub)

        viewModel.migrationError?.let { error ->
            Spacer(Modifier.height(8.dp))
            StatusPill(S.voiceEngine.catalogMigrationFailed, PillTone.Warn, Modifier.testTag("voice-catalog-migration-error"))
            FooterNote(error.detail)
        }

        if (snapshot.error != null) {
            Spacer(Modifier.height(12.dp))
            StatusPill(S.voiceEngine.catalogReadFailed, PillTone.Warn, Modifier.testTag("voice-catalog-read-failed"))
            Spacer(Modifier.height(12.dp))
            EzerButton(
                S.voiceEngine.catalogRepair,
                onClick = { confirmingRepair = true },
                modifier = Modifier.fillMaxWidth().testTag("voice-catalog-repair"),
            )
            return@SubPage
        }

        Spacer(Modifier.height(8.dp))
        EzerButton(
            S.voiceEngine.catalogAdd,
            onClick = {
                editing = null
                sheetOpen = true
            },
            modifier = Modifier.fillMaxWidth().testTag("voice-catalog-add"),
        )

        val services = snapshot.services.filter { it.id != OnDeviceCatalog.SERVICE_ID }
        val groups = snapshot.models.groupBy { it.serviceId }
        if (services.isEmpty() && snapshot.models.none { it.serviceId != OnDeviceCatalog.SERVICE_ID }) {
            EmptyNote(S.voiceEngine.catalogEmpty, Modifier.testTag("voice-catalog-empty"))
        }

        services.forEach { service ->
            val models = groups[service.id].orEmpty()
            ServiceGroup(
                service = service,
                models = models,
                snapshot = snapshot,
                onEdit = { model ->
                    editing = model
                    sheetOpen = true
                },
                onDelete = { model -> deleting = model },
                onTest = { ref, request -> viewModel.test(ref, request) },
                onFinish = { ref -> viewModel.finishStt(ref) },
                onStop = { ref -> viewModel.stopProbe(ref) },
                probeState = { ref -> viewModel.probeFingerprint(ref)?.let { probes[it] } ?: VoiceProbeUi.Idle },
                probeTranscript = { ref -> viewModel.probeFingerprint(ref)?.let { transcripts[it] }.orEmpty() },
            )
        }
    }

    if (sheetOpen) {
        VoiceCatalogSheet(
            viewModel = viewModel,
            editing = editing,
            onDismiss = { sheetOpen = false },
        )
    }

    deleting?.let { model ->
        val c = EzerTheme.colors
        EzerDialog(
            onDismissRequest = { deleting = null },
            title = { Text(S.voiceEngine.catalogDeleteModelTitle(model = voiceModelDisplayName(model))) },
            text = { Text(S.voiceEngine.catalogDeleteModelBody) },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(S.design.cancel) } },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteModel(VoiceModelRef(model.serviceId, model.id, VoiceCapability.STT))
                        deleting = null
                    },
                    modifier = Modifier.testTag("voice-catalog-delete-confirm"),
                ) { Text(S.voiceEngine.catalogDelete, color = c.bad) }
            },
        )
    }

    if (confirmingRepair) {
        val c = EzerTheme.colors
        EzerDialog(
            onDismissRequest = { confirmingRepair = false },
            title = { Text(S.voiceEngine.catalogRepairTitle) },
            text = { Text(S.voiceEngine.catalogRepairBody) },
            dismissButton = { TextButton(onClick = { confirmingRepair = false }) { Text(S.design.cancel) } },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingRepair = false
                        scope.launch { viewModel.repairCorruptCatalog() }
                    },
                    modifier = Modifier.testTag("voice-catalog-repair-confirm"),
                ) { Text(S.voiceEngine.catalogRepair, color = c.bad) }
            },
        )
    }
}

private fun VoiceCatalogViewModel.test(ref: VoiceModelRef, request: TtsRequest?) {
    when (ref.capability) {
        VoiceCapability.STT -> verifyStt(ref)
        VoiceCapability.TTS -> verifyTts(ref, requireNotNull(request) { "TTS test requires sample text" })
        VoiceCapability.REALTIME -> verifyRealtime(ref)
    }
}

@Composable
private fun ServiceGroup(
    service: VoiceService,
    models: List<VoiceModel>,
    snapshot: VoiceCatalogSnapshot,
    onEdit: (VoiceModel) -> Unit,
    onDelete: (VoiceModel) -> Unit,
    onTest: (VoiceModelRef, TtsRequest?) -> Unit,
    onFinish: (VoiceModelRef) -> Unit,
    onStop: (VoiceModelRef) -> Unit,
    probeState: (VoiceModelRef) -> VoiceProbeUi,
    probeTranscript: (VoiceModelRef) -> String,
) {
    val system = service.id == SttSelectionController.SYSTEM_STT_SERVICE.id
    GroupCard(Modifier.padding(top = 12.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(service.name, Modifier.weight(1f), style = EzerType.Body.copy(fontWeight = FontWeight.SemiBold), color = EzerTheme.colors.ink)
            Text(
                accountLabel(service.account),
                style = EzerType.Hint,
                color = EzerTheme.colors.ink3,
                modifier = Modifier.testTag("voice-service-account-${service.id}"),
            )
        }
        models.forEach { model ->
            ModelRow(
                model = model,
                system = system && (model.id == SttSelectionController.SYSTEM_STT_MODEL.id || model.id == TtsSelectionController.SYSTEM_TTS_MODEL.id),
                snapshot = snapshot,
                onEdit = { onEdit(model) },
                onDelete = { onDelete(model) },
                onTest = onTest,
                onFinish = onFinish,
                onStop = onStop,
                probeState = probeState,
                probeTranscript = probeTranscript,
            )
        }
    }
}

@Composable
private fun ModelRow(
    model: VoiceModel,
    system: Boolean,
    snapshot: VoiceCatalogSnapshot,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onTest: (VoiceModelRef, TtsRequest?) -> Unit,
    onFinish: (VoiceModelRef) -> Unit,
    onStop: (VoiceModelRef) -> Unit,
    probeState: (VoiceModelRef) -> VoiceProbeUi,
    probeTranscript: (VoiceModelRef) -> String,
) {
    val c = EzerTheme.colors
    val ttsSampleText = S.voiceEngine.catalogTtsSample
    Column(
        Modifier
            .fillMaxWidth()
            .testTag("voice-model-${model.id}"),
    ) {
        HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = c.hair)
        Column(Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(voiceModelDisplayName(model), style = EzerType.Body.copy(fontWeight = FontWeight.SemiBold), color = c.ink)
                    Text(model.id, style = EzerType.Hint, color = c.ink3)
                }
                if (!system) {
                    TextButton(onClick = onEdit, modifier = Modifier.testTag("voice-model-edit-${model.id}")) {
                        Text(S.voiceEngine.catalogEdit)
                    }
                    TextButton(onClick = onDelete, modifier = Modifier.testTag("voice-model-delete-${model.id}")) {
                        Text(S.voiceEngine.catalogDelete)
                    }
                }
            }

            Column(
                Modifier.padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                model.stt?.let { binding ->
                    val ref = VoiceModelRef(model.serviceId, model.id, VoiceCapability.STT)
                    CapabilityRow(
                        label = S.voiceEngine.catalogCapStt,
                        protocol = sttProtocolLabel(binding.protocol),
                        ui = probeState(ref),
                        transcript = probeTranscript(ref),
                        verified = snapshot.verified(ref),
                        testLabel = S.voiceEngine.catalogTest,
                        tag = "voice-cap-stt-${model.id}",
                        onTest = { onTest(ref, null) },
                        onFinish = { onFinish(ref) },
                        onStop = { onStop(ref) },
                    )
                }
                model.tts?.let { binding ->
                    val ref = VoiceModelRef(model.serviceId, model.id, VoiceCapability.TTS)
                    CapabilityRow(
                        label = S.voiceEngine.catalogCapTts,
                        protocol = ttsProtocolLabel(binding.protocol),
                        ui = probeState(ref),
                        transcript = "",
                        verified = snapshot.verified(ref),
                        testLabel = S.voiceEngine.catalogTryTts,
                        tag = "voice-cap-tts-${model.id}",
                        onTest = { onTest(ref, TtsRequest(ttsSampleText)) },
                        onFinish = {},
                        onStop = { onStop(ref) },
                    )
                }
                model.realtime?.let { binding ->
                    val ref = VoiceModelRef(model.serviceId, model.id, VoiceCapability.REALTIME)
                    CapabilityRow(
                        label = S.voiceEngine.catalogCapRealtime,
                        protocol = realtimeProtocolLabel(binding.protocol),
                        ui = probeState(ref),
                        transcript = "",
                        verified = snapshot.verified(ref),
                        testLabel = S.voiceEngine.catalogTestRealtime,
                        tag = "voice-cap-rt-${model.id}",
                        onTest = { onTest(ref, null) },
                        onFinish = {},
                        onStop = { onStop(ref) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CapabilityRow(
    label: String,
    protocol: String,
    ui: VoiceProbeUi,
    transcript: String,
    verified: Boolean,
    testLabel: String,
    tag: String,
    onTest: () -> Unit,
    onFinish: () -> Unit,
    onStop: () -> Unit,
) {
    val c = EzerTheme.colors
    Column(Modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(label, style = EzerType.Caption.copy(fontWeight = FontWeight.Medium), color = c.ink2)
                    Text("·", style = EzerType.Hint, color = c.ink3)
                    Text(
                        protocol,
                        style = EzerType.Hint,
                        color = c.ink3,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
                when (ui) {
                    VoiceProbeUi.Idle -> StatusPill(
                        if (verified) S.voiceEngine.catalogVerified else S.voiceEngine.catalogUnverified,
                        if (verified) PillTone.Ok else PillTone.Warn,
                    )
                    VoiceProbeUi.Running -> StatusPill(S.voiceEngine.catalogTesting, PillTone.Warn)
                    is VoiceProbeUi.Listening -> if (ui.converting) {
                        StatusPill(S.voiceEngine.catalogTesting, PillTone.Warn)
                    }
                    VoiceProbeUi.Playing -> StatusPill(S.voiceEngine.playing, PillTone.Ok)
                    is VoiceProbeUi.Failed -> Text(voiceErrorText(ui.error), style = EzerType.Hint, color = c.bad)
                    VoiceProbeUi.Verified -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        StatusPill(S.voiceEngine.catalogVerified, PillTone.Ok)
                        if (transcript.isNotBlank()) {
                            Text(
                                "“$transcript”",
                                style = EzerType.Hint,
                                color = c.ink2,
                                maxLines = 2,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            EzerButton(
                text = if (ui.isActive) S.design.chatAudioStop else testLabel,
                onClick = if (ui.isActive) onStop else onTest,
                kind = if (ui.isActive) ButtonKind.Secondary else ButtonKind.Tonal,
                size = ButtonSize.Small,
            )
        }
        if (ui is VoiceProbeUi.Listening && !ui.converting) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(c.fill, EzerShapes.Button)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    VoiceWave(ui.level, flat = false, reduceMotion = EzerTheme.reduceMotion, color = c.accent)
                    Text(
                        ui.transcript.ifBlank { S.voiceEngine.catalogListening },
                        style = EzerType.Hint,
                        color = c.ink2,
                    )
                }
                if (ui.canFinish) {
                    EzerButton(
                        text = S.voiceEngine.resultDone,
                        onClick = onFinish,
                        kind = ButtonKind.Primary,
                        size = ButtonSize.Small,
                    )
                }
            }
        }
    }
}

private fun VoiceCatalogSnapshot.verified(ref: VoiceModelRef): Boolean =
    verifications.any { it.ref == ref && it.scope.isEmpty() && it.status == VoiceVerification.Verified }

@Composable
private fun accountLabel(account: VoiceAccount): String = when (account) {
    is VoiceAccount.ExistingProvider -> account.providerId
    is VoiceAccount.VoiceOwned -> account.secretId
    VoiceAccount.None -> S.voiceEngine.catalogAccountNone
}

// ---------- add / edit sheet ----------

internal enum class AccountSource { Existing, Owned, None }

/** Which identifier the active account source requires. */
internal enum class AccountFieldError { ProviderId, OwnedName, ServiceName }

internal data class CatalogFormErrors(
    val accountError: AccountFieldError? = null,
    val modelIdMissing: Boolean = false,
) {
    val hasError: Boolean get() = accountError != null || modelIdMissing
}

internal fun validateCatalogForm(
    editing: VoiceModel?,
    accountSource: AccountSource,
    providerId: String,
    secretId: String,
    serviceName: String,
    modelId: String,
): CatalogFormErrors =
    CatalogFormErrors(
        accountError = if (editing == null) {
            when (accountSource) {
                AccountSource.Existing -> if (providerId.isBlank()) AccountFieldError.ProviderId else null
                AccountSource.Owned -> if (secretId.isBlank()) AccountFieldError.OwnedName else null
                AccountSource.None -> if (serviceName.isBlank()) AccountFieldError.ServiceName else null
            }
        } else null,
        modelIdMissing = editing == null && modelId.isBlank(),
    )

private class CatalogForm {
    var accountError by mutableStateOf<AccountFieldError?>(null)
    var modelIdMissing by mutableStateOf(false)
    var accountSource by mutableStateOf(AccountSource.None)
    var serviceName by mutableStateOf("")
    var providerId by mutableStateOf("")
    var secretId by mutableStateOf("")
    var apiKey by mutableStateOf("")
    var appId by mutableStateOf("")
    var accessKey by mutableStateOf("")
    var modelId by mutableStateOf("")
    var displayName by mutableStateOf("")
    var sttOn by mutableStateOf(false)
    var sttProtocol by mutableStateOf(SttProtocol.AudioTranscriptions)
    var sttEndpoint by mutableStateOf("")
    var ttsOn by mutableStateOf(false)
    var ttsProtocol by mutableStateOf(TtsProtocol.OpenAiSpeech)
    var ttsEndpoint by mutableStateOf("")
    var realtimeOn by mutableStateOf(false)
    var realtimeProtocol by mutableStateOf(RealtimeProtocol.OpenAiRealtime)
    var realtimeEndpoint by mutableStateOf("")

    fun applyErrors(errors: CatalogFormErrors) {
        accountError = errors.accountError
        modelIdMissing = errors.modelIdMissing
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun VoiceCatalogSheet(
    viewModel: VoiceCatalogViewModel,
    editing: VoiceModel?,
    onDismiss: () -> Unit,
) {
    val snapshot by viewModel.snapshot.collectAsStateWithLifecycle()
    val existingService = editing?.let { model ->
        snapshot.services.firstOrNull { it.id == model.serviceId }
    }
    val form = remember(editing) {
        CatalogForm().apply {
            existingService?.let { service ->
                accountSource = when (service.account) {
                    is VoiceAccount.ExistingProvider -> AccountSource.Existing
                    is VoiceAccount.VoiceOwned -> AccountSource.Owned
                    VoiceAccount.None -> AccountSource.None
                }
                serviceName = service.name
                providerId = (service.account as? VoiceAccount.ExistingProvider)?.providerId.orEmpty()
                secretId = if (service.account is VoiceAccount.VoiceOwned) service.name else ""
            }
            editing?.let { model ->
                modelId = model.id
                displayName = model.displayName
                sttOn = model.stt != null
                sttProtocol = model.stt?.protocol ?: SttProtocol.AudioTranscriptions
                sttEndpoint = model.stt?.endpoint.orEmpty()
                ttsOn = model.tts != null
                ttsProtocol = model.tts?.protocol ?: TtsProtocol.OpenAiSpeech
                ttsEndpoint = model.tts?.endpoint.orEmpty()
                realtimeOn = model.realtime != null
                realtimeProtocol = model.realtime?.protocol ?: RealtimeProtocol.OpenAiRealtime
                realtimeEndpoint = model.realtime?.endpoint.orEmpty()
            }
        }
    }
    val c = EzerTheme.colors
    val ttsSampleText = S.voiceEngine.catalogTtsSample

    EzerSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp)
                .testTag("voice-catalog-sheet"),
        ) {
            Text(
                if (editing == null) S.voiceEngine.catalogAdd else S.voiceEngine.catalogEdit,
                style = EzerType.Title, color = c.ink,
            )

            if (editing == null) {
                GroupLabel(S.voiceEngine.catalogAccount)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SelectChip(
                        S.voiceEngine.catalogAccountExisting, form.accountSource == AccountSource.Existing,
                        { form.accountSource = AccountSource.Existing; form.accountError = null }, Modifier.testTag("voice-catalog-account-existing"),
                    )
                    SelectChip(
                        S.voiceEngine.catalogAccountOwned, form.accountSource == AccountSource.Owned,
                        { form.accountSource = AccountSource.Owned; form.accountError = null }, Modifier.testTag("voice-catalog-account-owned"),
                    )
                    SelectChip(
                        S.voiceEngine.catalogAccountNone, form.accountSource == AccountSource.None,
                        { form.accountSource = AccountSource.None; form.accountError = null }, Modifier.testTag("voice-catalog-account-none"),
                    )
                }
                when (form.accountSource) {
                    AccountSource.Existing -> SheetField(
                        S.voiceEngine.catalogProviderId, form.providerId,
                        { form.providerId = it; form.accountError = null }, tag = "voice-catalog-provider-id",
                        placeholder = S.voiceEngine.catalogProviderIdPlaceholder,
                        error = form.accountError == AccountFieldError.ProviderId,
                        errorText = S.voiceEngine.catalogProviderIdRequired,
                    )
                    AccountSource.Owned -> {
                        SheetField(
                            S.voiceEngine.catalogAccountOwned, form.secretId,
                            { form.secretId = it; form.accountError = null }, tag = "voice-catalog-owned-name",
                            placeholder = S.voiceEngine.catalogAccountOwnedPlaceholder,
                            error = form.accountError == AccountFieldError.OwnedName,
                            errorText = S.voiceEngine.catalogAccountNameRequired,
                        )
                        SheetField(
                            S.voiceEngine.catalogApiKey, form.apiKey, { form.apiKey = it },
                            tag = "voice-catalog-api-key", secret = true,
                            placeholder = S.voiceEngine.catalogApiKeyPlaceholder,
                        )
                        SheetField(
                            S.voiceEngine.catalogAppId, form.appId, { form.appId = it },
                            tag = "voice-catalog-app-id",
                            placeholder = S.voiceEngine.catalogAppIdPlaceholder,
                        )
                        SheetField(
                            S.voiceEngine.catalogAccessKey, form.accessKey, { form.accessKey = it },
                            tag = "voice-catalog-access-key", secret = true,
                            placeholder = S.voiceEngine.catalogAccessKeyPlaceholder,
                        )
                    }
                    AccountSource.None -> SheetField(
                        S.voiceEngine.catalogServiceName, form.serviceName,
                        { form.serviceName = it; form.accountError = null }, tag = "voice-catalog-service-name",
                        placeholder = S.voiceEngine.catalogServiceNamePlaceholder,
                        error = form.accountError == AccountFieldError.ServiceName,
                        errorText = S.voiceEngine.catalogServiceNameRequired,
                    )
                }
            } else {
                Text(existingService?.name.orEmpty(), style = EzerType.Body, color = c.ink2)
            }

            if (editing == null) {
                SheetField(
                    S.voiceEngine.catalogModelId, form.modelId,
                    { form.modelId = it; form.modelIdMissing = false }, tag = "voice-catalog-model-id",
                    placeholder = S.voiceEngine.catalogModelIdHint,
                    error = form.modelIdMissing,
                    errorText = S.voiceEngine.catalogModelIdRequired,
                )
            }
            SheetField(
                S.voiceEngine.catalogDisplayName, form.displayName,
                { form.displayName = it }, tag = "voice-catalog-display-name",
                placeholder = S.voiceEngine.catalogDisplayNamePlaceholder,
            )

            GroupLabel(S.voiceEngine.catalogCapabilities)
            CapabilityToggle(S.voiceEngine.catalogCapStt, form.sttOn, { form.sttOn = it }, "voice-catalog-cap-stt")
            if (form.sttOn) {
                ProtocolBlock(
                    S.voiceEngine.catalogSttProtocol,
                    SttProtocol.entries.filter { it != SttProtocol.OnDevice }.map { it to sttProtocolLabel(it) },
                    form.sttProtocol.name,
                    { name -> form.sttProtocol = SttProtocol.valueOf(name) },
                    "voice-catalog-stt-protocol",
                )
                if (form.sttProtocol != SttProtocol.AndroidSystem) {
                    SheetField(
                        S.voiceEngine.catalogEndpoint, form.sttEndpoint, { form.sttEndpoint = it },
                        tag = "voice-catalog-stt-endpoint",
                        placeholder = S.voiceEngine.catalogEndpointPlaceholder,
                        keyboardType = KeyboardType.Uri,
                    )
                }
            }

            CapabilityToggle(S.voiceEngine.catalogCapTts, form.ttsOn, { form.ttsOn = it }, "voice-catalog-cap-tts")
            if (form.ttsOn) {
                ProtocolBlock(
                    S.voiceEngine.catalogTtsProtocol,
                    TtsProtocol.entries.map { it to ttsProtocolLabel(it) },
                    form.ttsProtocol.name,
                    { name -> form.ttsProtocol = TtsProtocol.valueOf(name) },
                    "voice-catalog-tts-protocol",
                )
                if (form.ttsProtocol != TtsProtocol.AndroidSystem) {
                    SheetField(
                        S.voiceEngine.catalogEndpoint, form.ttsEndpoint, { form.ttsEndpoint = it },
                        tag = "voice-catalog-tts-endpoint",
                        placeholder = S.voiceEngine.catalogEndpointPlaceholder,
                        keyboardType = KeyboardType.Uri,
                    )
                }
            }

            CapabilityToggle(S.voiceEngine.catalogCapRealtime, form.realtimeOn, { form.realtimeOn = it }, "voice-catalog-cap-rt")
            if (form.realtimeOn) {
                ProtocolBlock(
                    S.voiceEngine.catalogRealtimeProtocol,
                    RealtimeProtocol.entries.map { it to realtimeProtocolLabel(it) },
                    form.realtimeProtocol.name,
                    { name -> form.realtimeProtocol = RealtimeProtocol.valueOf(name) },
                    "voice-catalog-rt-protocol",
                )
                SheetField(
                    S.voiceEngine.catalogEndpoint, form.realtimeEndpoint, { form.realtimeEndpoint = it },
                    tag = "voice-catalog-rt-endpoint",
                    placeholder = S.voiceEngine.catalogEndpointPlaceholder,
                    keyboardType = KeyboardType.Uri,
                )
            }

            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                EzerButton(
                    S.design.cancel, onDismiss, Modifier.weight(1f),
                    kind = ButtonKind.Secondary, size = com.shlok.ezer.ui.components.ButtonSize.Large,
                )
                EzerButton(
                    S.voiceEngine.catalogSaveUnverified,
                    { if (save(form, editing, existingService, viewModel, test = false, sampleText = ttsSampleText)) onDismiss() },
                    Modifier.weight(1f).testTag("voice-catalog-save-unverified"),
                )
            }
            Spacer(Modifier.height(8.dp))
            EzerButton(
                S.voiceEngine.catalogSaveTest,
                { if (save(form, editing, existingService, viewModel, test = true, sampleText = ttsSampleText)) onDismiss() },
                Modifier.fillMaxWidth().testTag("voice-catalog-save-test"),
                kind = ButtonKind.Tonal,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProtocolBlock(
    title: String,
    options: List<Pair<Enum<*>, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    tag: String,
) {
    GroupLabel(title)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (option, label) ->
            SelectChip(
                label,
                option.name == selected,
                { onSelect(option.name) },
                Modifier.testTag("$tag-${option.name}"),
                small = true,
            )
        }
    }
}

internal fun editedSttBinding(saved: SttBinding?, protocol: SttProtocol, endpoint: String): SttBinding =
    if (saved?.protocol == protocol) saved.copy(endpoint = endpoint) else SttBinding(protocol, endpoint = endpoint)

internal fun editedTtsBinding(saved: TtsBinding?, protocol: TtsProtocol, endpoint: String): TtsBinding =
    if (saved?.protocol == protocol) saved.copy(endpoint = endpoint) else TtsBinding(protocol, endpoint = endpoint)

internal fun editedRealtimeBinding(saved: RealtimeBinding?, protocol: RealtimeProtocol, endpoint: String): RealtimeBinding =
    if (saved?.protocol == protocol) saved.copy(endpoint = endpoint) else RealtimeBinding(protocol, endpoint = endpoint)

internal fun ownedVoiceService(name: String): VoiceService {
    val trimmed = name.trim()
    return VoiceService("owned:$trimmed", trimmed, VoiceAccount.VoiceOwned(VoiceCredentialStore.secretIdFor(trimmed)))
}

private fun save(
    form: CatalogForm,
    editing: VoiceModel?,
    existingService: VoiceService?,
    viewModel: VoiceCatalogViewModel,
    test: Boolean,
    sampleText: String,
): Boolean {
    val errors = validateCatalogForm(
        editing, form.accountSource, form.providerId, form.secretId, form.serviceName, form.modelId,
    )
    form.applyErrors(errors)
    if (errors.hasError) return false
    val service = existingService ?: when (form.accountSource) {
        AccountSource.Existing -> VoiceService(
            "provider:${form.providerId.trim()}", form.providerId.trim(), VoiceAccount.ExistingProvider(form.providerId.trim()),
        )
        AccountSource.Owned -> ownedVoiceService(form.secretId)
        AccountSource.None -> VoiceService(
            "local:${form.serviceName.trim()}", form.serviceName.trim(), VoiceAccount.None,
        )
    }
    val credentials = if (form.accountSource == AccountSource.Owned && editing == null) {
        VoiceCredentials(apiKey = form.apiKey, appId = form.appId, accessKey = form.accessKey)
            .takeIf { it.configured }
    } else null
    val model = VoiceModel(
        serviceId = service.id,
        id = if (editing == null) form.modelId.trim() else editing.id,
        displayName = form.displayName.trim()
            .ifBlank { if (editing == null) form.modelId.trim() else editing.displayName.ifBlank { editing.id } },
        stt = if (form.sttOn) editedSttBinding(editing?.stt, form.sttProtocol, form.sttEndpoint.trim()) else null,
        tts = if (form.ttsOn) editedTtsBinding(editing?.tts, form.ttsProtocol, form.ttsEndpoint.trim()) else null,
        realtime = if (form.realtimeOn) {
            editedRealtimeBinding(editing?.realtime, form.realtimeProtocol, form.realtimeEndpoint.trim())
        } else null,
    )
    viewModel.saveService(service, credentials)
    viewModel.saveUnverified(model)
    if (test) {
        model.capabilities.forEach { capability ->
            val ref = VoiceModelRef(service.id, model.id, capability)
            viewModel.test(ref, if (capability == VoiceCapability.TTS) TtsRequest(sampleText) else null)
        }
    }
    return true
}

@Composable
private fun SheetField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    tag: String,
    secret: Boolean = false,
    placeholder: String = "",
    error: Boolean = false,
    errorText: String = "",
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    val c = EzerTheme.colors
    var revealed by remember { mutableStateOf(false) }
    val transformed = secret && !revealed
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Text(label, style = EzerType.Hint, color = if (error) c.bad else c.ink3)
        Row(
            Modifier.fillMaxWidth().padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BasicTextField(
                value = value,
                onValueChange = onChange,
                modifier = Modifier.weight(1f).testTag(tag).nameWhenEmpty(value, label),
                singleLine = true,
                textStyle = EzerType.Body.copy(color = c.ink),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (secret) KeyboardType.Password else keyboardType,
                    autoCorrectEnabled = false,
                ),
                visualTransformation = if (transformed) PasswordVisualTransformation() else VisualTransformation.None,
                decorationBox = { inner ->
                    if (value.isEmpty() && placeholder.isNotEmpty()) {
                        Text(
                            placeholder, style = EzerType.Body, color = c.ink3, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                },
            )
            if (secret) {
                SecretToggle(revealed, { revealed = !revealed }, Modifier.testTag("$tag-reveal").size(24.dp))
            }
        }
        HorizontalDivider(
            Modifier.padding(top = 6.dp),
            thickness = 0.5.dp,
            color = if (error) c.bad else c.hair,
        )
        if (error && errorText.isNotEmpty()) {
            Text(
                errorText,
                style = EzerType.Hint,
                color = c.bad,
                modifier = Modifier.padding(top = 4.dp).testTag("$tag-error"),
            )
        }
    }
}

@Composable
private fun CapabilityToggle(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit, tag: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .testTag(tag)
            .toggleable(checked, role = Role.Switch, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(label, Modifier.weight(1f), style = EzerType.Body, color = EzerTheme.colors.ink)
        EzerSwitch(checked, null)
    }
}

// ---------- protocol display labels ----------

@Composable
private fun sttProtocolLabel(protocol: SttProtocol): String = vendorProtocolName(protocol.name) ?: (when (protocol) {
        SttProtocol.AndroidSystem -> S.voiceEngine.catalogProtocolSttAndroidSystem
        SttProtocol.AudioTranscriptions -> S.voiceEngine.catalogProtocolSttAudioTranscriptions
        SttProtocol.ChatInputAudio -> S.voiceEngine.catalogProtocolSttChatInputAudio
        SttProtocol.GeminiInline -> S.voiceEngine.catalogProtocolSttGeminiInline
        SttProtocol.FunAsrStreaming -> S.voiceEngine.catalogProtocolSttFunasrStreaming
        SttProtocol.BailianStreaming -> S.voiceEngine.catalogProtocolSttBailianStreaming
        else -> S.voiceEngine.catalogProtocolSttAudioTranscriptions
    })

@Composable
private fun ttsProtocolLabel(protocol: TtsProtocol): String = vendorProtocolName(protocol.name) ?: (when (protocol) {
        TtsProtocol.AndroidSystem -> S.voiceEngine.catalogProtocolTtsAndroidSystem
        TtsProtocol.OpenAiSpeech -> S.voiceEngine.catalogProtocolTtsOpenaiSpeech
        TtsProtocol.GeminiTts -> S.voiceEngine.catalogProtocolTtsGeminiTts
        TtsProtocol.ChatCompletionsAudio -> S.voiceEngine.catalogProtocolTtsChatCompletionsAudio
        else -> S.voiceEngine.catalogProtocolTtsOpenaiSpeech
    })

/** Vendor-specific protocols are labelled by the vendor's own (untranslated) product name. */
private fun vendorProtocolName(name: String): String? = when (name) {
    "ElevenLabsUpload", "ElevenLabsSpeech" -> "ElevenLabs"
    "DeepgramUpload", "DeepgramSpeak" -> "Deepgram"
    "AzureShortAudio", "AzureSpeech" -> "Azure Speech"
    "BailianQwenTts" -> "Qwen TTS"
    "BailianQwenAsr" -> "Qwen ASR"
    "MiniMaxT2a" -> "MiniMax T2A"
    "OpenAiRealtimeSpeech" -> "OpenAI Realtime"
    else -> null
}

@Composable
private fun realtimeProtocolLabel(protocol: RealtimeProtocol): String = (when (protocol) {
        RealtimeProtocol.OpenAiRealtime -> S.voiceEngine.catalogProtocolRealtimeOpenaiRealtime
    })
