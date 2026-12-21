package com.shlok.ezer.calls.ui
import com.shlok.ezer.voice.*

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.shlok.ezer.R
import com.shlok.ezer.calls.*
import com.shlok.ezer.ui.components.*
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.voice.model.VoiceCapability
import com.shlok.ezer.voice.model.VoiceCatalogSnapshot
import com.shlok.ezer.voice.model.VoiceModelRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.shlok.ezer.memory.ui.Row

@Composable
internal fun CallVoiceProfilesScreen(runtime: CallRuntime, onBack: () -> Unit) {
    val profiles by runtime.voiceProfiles.state.collectAsState()
    val config by runtime.settings.state.collectAsState()
    val scope = rememberCoroutineScope()
    val failureText = stringResource(R.string.calls_action_failed)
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

    PageScaffold(stringResource(R.string.calls_voice_service), onBack, Modifier.testTag("call-voice-profiles")) {
        PageIntro(stringResource(R.string.calls_voice_profiles_intro))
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
                    if (selected) Icon(EzerIcons.Check, stringResource(R.string.calls_voice_selected), tint = EzerTheme.colors.accent)
                    else RowChevron()
                }
                Text(
                    stringResource(when {
                        !profile.credentialsConfigured -> R.string.calls_key_missing
                        !profile.connectionTested -> R.string.calls_voice_status_untested
                        else -> R.string.calls_voice_status_tested
                    }),
                    Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (profile.connectionTested) EzerTheme.colors.ok else EzerTheme.colors.ink3,
                )
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (!selected) TextButton(onClick = { perform { runtime.selectVoiceProfile(profile.id) } }, enabled = !busy,
                        modifier = Modifier.testTag("call-voice-select-${profile.id}")) {
                        Text(stringResource(R.string.calls_voice_select))
                    }
                    TextButton(onClick = { perform { runtime.testVoiceProfile(profile.id) } },
                        enabled = !busy && profile.credentialsConfigured,
                        modifier = Modifier.testTag("call-voice-test-${profile.id}")) {
                        Text(stringResource(if (busy) R.string.calls_voice_testing else R.string.calls_voice_test))
                    }
                    if (!selected) TextButton(onClick = { deleting = profile }, enabled = !busy) {
                        Text(stringResource(R.string.calls_voice_delete), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
        CallPrimaryButton(stringResource(R.string.calls_voice_add), !busy, { adding = true }, Modifier.testTag("call-voice-add"))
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
            title = { Text(stringResource(R.string.calls_voice_delete)) },
            text = { Text(stringResource(R.string.calls_voice_delete_confirm, profile.name)) },
            confirmButton = {
                TextButton(onClick = { perform { runtime.deleteVoiceProfile(profile.id).also { if (it.ok) deleting = null } } }, enabled = !busy) {
                    Text(stringResource(R.string.calls_voice_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.calls_cancel)) } },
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
    val defaultName = stringResource(R.string.calls_voice_default_name)
    val protocol = profile?.protocol ?: CallVoiceProtocol.OPENAI_REALTIME
    var name by remember(profile) { mutableStateOf(profile?.name ?: defaultName) }
    var endpoint by remember(profile) { mutableStateOf(profile?.endpoint ?: OpenAiCallProtocol.ENDPOINT) }
    var model by remember(profile) { mutableStateOf(profile?.model ?: OpenAiCallProtocol.MODEL) }
    var speaker by remember(profile) { mutableStateOf(profile?.speaker ?: OpenAiCallProtocol.VOICE) }
    var apiKey by remember(profile) { mutableStateOf("") }
    val id = profile?.id.orEmpty()
    val configured = profile?.credentialsConfigured == true
    val valid = name.isNotBlank() && endpoint.startsWith("wss://") && model.isNotBlank()
    EzerDialog(
        onDismissRequest = { if (!externalBusy) onDismiss() },
        title = { Text(stringResource(if (profile == null) R.string.calls_voice_add else R.string.calls_voice_edit)) },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.calls_voice_protocol), style = MaterialTheme.typography.bodySmall, color = EzerTheme.colors.ink3)
                EzerTextField(name, { name = it.take(CallVoiceProfile.MAX_NAME) }, Modifier.fillMaxWidth().testTag("call-voice-name"),
                    label = { Text(stringResource(R.string.calls_voice_name)) }, singleLine = true, enabled = !externalBusy)
                EzerTextField(endpoint, { endpoint = it.take(CallVoiceProfile.MAX_ENDPOINT) }, Modifier.fillMaxWidth().testTag("call-voice-endpoint"),
                    label = { Text(stringResource(R.string.calls_voice_endpoint)) }, singleLine = true, enabled = false)
                EzerTextField(model, { model = it.take(CallVoiceProfile.MAX_MODEL) }, Modifier.fillMaxWidth().testTag("call-voice-model"),
                    label = { Text(stringResource(R.string.calls_voice_model)) }, singleLine = true, enabled = !externalBusy)
                EzerTextField(speaker, { speaker = it.take(CallPolicy.MAX_SPEAKER_CHARS) }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.calls_speaker)) }, singleLine = true, enabled = !externalBusy)
                HorizontalDivider()
                EzerTextField(
                    apiKey,
                    { apiKey = it },
                    Modifier.fillMaxWidth().testTag("call-voice-credential"),
                    label = { Text(stringResource(R.string.voice_field_api_key)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true,
                    enabled = !externalBusy,
                    supportingText = { Text(stringResource(if (configured) R.string.calls_voice_credentials_keep else R.string.calls_voice_openai_key)) },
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
            ) { Text(stringResource(R.string.calls_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !externalBusy) { Text(stringResource(R.string.calls_cancel)) } },
    )
}
