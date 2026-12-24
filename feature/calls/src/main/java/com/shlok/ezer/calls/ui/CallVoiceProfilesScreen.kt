package com.shlok.ezer.calls.ui

import com.shlok.ezer.ui.components.rememberLeave
import com.shlok.ezer.ui.components.named
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shlok.ezer.voice.*

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.shlok.ezer.calls.*
import com.shlok.ezer.ui.components.*
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.voiceEngine
import com.shlok.ezer.strings.calls

@Composable
internal fun CallVoiceProfilesScreen(runtime: CallRuntime, onBack: () -> Unit) {
    val profiles by runtime.voiceProfiles.state.collectAsStateWithLifecycle()
    val config by runtime.settings.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val failureText = S.calls.actionFailed
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<CallActionResult?>(null) }
    var editing by remember { mutableStateOf<CallVoiceProfile?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<CallVoiceProfile?>(null) }

    fun perform(action: suspend () -> CallActionResult) {
        if (busy) return
        busy = true
        feedback = null
        scope.launch {
            try {
                feedback = action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                feedback = CallActionResult(false, e.callText() ?: CallText.raw(failureText))
            } finally {
                busy = false
            }
        }
    }

    PageScaffold(S.calls.voiceService, onBack, Modifier.testTag("call-voice-profiles")) {
        PageIntro(S.calls.voiceProfilesIntro)
        feedback?.let { CallFeedback(it) }
        profiles.forEach { profile ->
            val selected = profile.id == config.activeVoiceProfileId
            EzerCard(Modifier.fillMaxWidth().testTag("call-voice-profile-${profile.id}")) {
                ListRow(
                    EzerIcons.Mic,
                    profile.name,
                    profile.model,
                    first = true,
                    onClick = { editing = profile },
                ) {
                    if (selected) Icon(EzerIcons.Check, S.calls.voiceSelected, tint = EzerTheme.colors.accent)
                    else RowChevron()
                }
                Text(
                    when {
                        !profile.credentialsConfigured -> S.calls.keyMissing
                        !profile.connectionTested -> S.calls.voiceStatusUntested
                        else -> S.calls.voiceStatusTested
                    },
                    Modifier.padding(horizontal = EzerTheme.rowInset),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (profile.connectionTested) EzerTheme.colors.ok else EzerTheme.colors.ink3,
                )
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (!selected) TextButton(onClick = { perform { runtime.selectVoiceProfile(profile.id) } }, enabled = !busy,
                        modifier = Modifier.testTag("call-voice-select-${profile.id}")) {
                        Text(S.calls.voiceSelect)
                    }
                    TextButton(onClick = { perform { runtime.testVoiceProfile(profile.id) } },
                        enabled = !busy && profile.credentialsConfigured,
                        modifier = Modifier.testTag("call-voice-test-${profile.id}")) {
                        Text(if (busy) S.calls.voiceTesting else S.calls.voiceTest)
                    }
                    if (!selected) TextButton(onClick = { deleting = profile }, enabled = !busy) {
                        Text(S.calls.voiceDelete, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
        CallPrimaryButton(S.calls.voiceAdd, !busy, { adding = true }, Modifier.testTag("call-voice-add"))
    }

    if (adding) CallVoiceProfileDialog(null, busy, { adding = false }) { profile, credentials ->
        perform {
            val result = runtime.saveVoiceProfile(profile, credentials)
            if (result.ok) adding = false
            result
        }
    }
    editing?.let { profile ->
        CallVoiceProfileDialog(profile, busy, { editing = null }) { edited, credentials ->
            perform {
                val result = runtime.saveVoiceProfile(edited, credentials)
                if (result.ok) editing = null
                result
            }
        }
    }
    deleting?.let { profile ->
        EzerDialog(
            onDismissRequest = { deleting = null },
            title = { Text(S.calls.voiceDeleteTitle(setup = profile.name.named())) },
            text = { Text(S.calls.voiceDeleteConfirm) },
            confirmButton = {
                TextButton(onClick = { perform { runtime.deleteVoiceProfile(profile.id).also { if (it.ok) deleting = null } } }, enabled = !busy) {
                    Text(S.calls.voiceDelete, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(S.calls.cancel) } },
        )
    }
}

@Composable
private fun CallVoiceProfileDialog(
    profile: CallVoiceProfile?,
    externalBusy: Boolean,
    onDismiss: () -> Unit,
    onSave: (CallVoiceProfile, LiveVoiceCredentials?) -> Unit,
) {
    val defaultName = S.calls.voiceDefaultName
    val protocol = profile?.protocol ?: CallVoiceProtocol.OPENAI_REALTIME
    var name by remember(profile) { mutableStateOf(profile?.name ?: defaultName) }
    var endpoint by remember(profile) { mutableStateOf(profile?.endpoint ?: OpenAiCallProtocol.ENDPOINT) }
    var model by remember(profile) { mutableStateOf(profile?.model ?: OpenAiCallProtocol.MODEL) }
    var speaker by remember(profile) { mutableStateOf(profile?.speaker ?: OpenAiCallProtocol.VOICE) }
    var apiKey by remember(profile) { mutableStateOf("") }
    val leave = rememberLeave(
        apiKey.isNotBlank() || name != (profile?.name ?: defaultName) || model != (profile?.model ?: OpenAiCallProtocol.MODEL) ||
            speaker != (profile?.speaker ?: OpenAiCallProtocol.VOICE), onLeave = onDismiss)
    val id = profile?.id.orEmpty()
    val configured = profile?.credentialsConfigured == true
    val valid = name.isNotBlank() && endpoint.startsWith("wss://") && model.isNotBlank()
    EzerDialog(
        onDismissRequest = { if (!externalBusy) leave() },
        title = { Text(if (profile == null) S.calls.voiceAdd else S.calls.voiceEdit) },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(S.calls.voiceProtocol, style = MaterialTheme.typography.bodySmall, color = EzerTheme.colors.ink3)
                EzerTextField(name, { name = it.take(CallVoiceProfile.MAX_NAME) }, Modifier.fillMaxWidth().testTag("call-voice-name"),
                    label = { Text(S.calls.voiceName) }, singleLine = true, enabled = !externalBusy)
                EzerTextField(endpoint, { endpoint = it.take(CallVoiceProfile.MAX_ENDPOINT) }, Modifier.fillMaxWidth().testTag("call-voice-endpoint"),
                    label = { Text(S.calls.voiceEndpoint) }, singleLine = true, enabled = false)
                EzerTextField(model, { model = it.take(CallVoiceProfile.MAX_MODEL) }, Modifier.fillMaxWidth().testTag("call-voice-model"),
                    label = { Text(S.calls.voiceModel) }, singleLine = true, enabled = !externalBusy)
                EzerTextField(speaker, { speaker = it.take(CallPolicy.MAX_SPEAKER_CHARS) }, Modifier.fillMaxWidth(),
                    label = { Text(S.calls.speaker) }, singleLine = true, enabled = !externalBusy)
                HorizontalDivider()
                EzerTextField(
                    apiKey,
                    { apiKey = it },
                    Modifier.fillMaxWidth().testTag("call-voice-credential"),
                    label = { Text(S.voiceEngine.fieldApiKey) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true,
                    enabled = !externalBusy,
                    supportingText = { Text(if (configured) S.calls.voiceCredentialsKeep else S.calls.voiceOpenaiKey) },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val credentials = apiKey.takeIf { it.isNotBlank() }?.let(::LiveVoiceCredentials)
                    onSave(CallVoiceProfile(id, name, protocol = protocol, endpoint = endpoint, model = model, speaker = speaker,
                        credentialsConfigured = configured, connectionTested = profile?.connectionTested == true), credentials)
                },
                enabled = valid && !externalBusy,
                modifier = Modifier.testTag("call-voice-save"),
            ) { Text(S.calls.save) }
        },
        dismissButton = { TextButton(onClick = leave, enabled = !externalBusy) { Text(S.calls.cancel) } },
    )
}
