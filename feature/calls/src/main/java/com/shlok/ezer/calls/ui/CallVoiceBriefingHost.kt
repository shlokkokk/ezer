package com.shlok.ezer.calls.ui
import com.shlok.ezer.voice.*

import com.shlok.ezer.ui.components.EzerDialog
import android.Manifest
import android.content.pm.PackageManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.shlok.ezer.calls.*
import com.shlok.ezer.calls.briefing.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.calls

internal class VoiceBriefingLauncher(val busy: Boolean, val start: (String, String?, String) -> Unit)

/** Permission, lifecycle, number and SIM ownership stay with the visible workspace. */
@Composable
internal fun rememberCallVoiceBriefing(
    runtime: CallRuntime,
    draft: CallTaskDraft,
    allowed: Boolean,
    profile: CallVoiceProfile,
    onAuthorized: (CallTaskSubmission) -> Unit,
): VoiceBriefingLauncher {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val resources = androidx.compose.ui.platform.LocalResources.current
    val controller = remember(runtime, profile.endpoint, profile.protocol) { VoiceBriefingController(context, scope, profile.endpoint, profile.protocol) }
    val voice by controller.state.collectAsStateWithLifecycle()
    val currentAllowed by rememberUpdatedState(allowed)
    val currentAuthorized by rememberUpdatedState(onAuthorized)
    var open by remember { mutableStateOf(false) }
    var starting by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<String?>(null) }
    var label by remember { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        detail = (if (granted) S.calls.voiceBriefingPermissionGranted else S.calls.voiceBriefingPermissionDenied)
    }
    fun cancel() { attempt++; starting = false; controller.cancel() }
    DisposableEffect(lifecycle, controller) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                attempt++; starting = false; controller.cancel(CallText.raw(S.calls.voiceBriefingLeftForeground))
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); controller.close() }
    }
    LaunchedEffect(allowed, draft.number, draft.simOverride) {
        if (!allowed && (starting || voice.active)) cancel()
    }
    if (open) {
        EzerDialog(
            onDismissRequest = { cancel(); open = false },
            title = { Text(S.calls.voiceBriefingStart) },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(label)
                    Text(when {
                        starting || voice.activity == VoiceBriefingActivity.CONNECTING -> S.calls.connecting
                        voice.activity == VoiceBriefingActivity.LISTENING -> S.calls.liveWaiting
                        voice.activity == VoiceBriefingActivity.CLOSING -> if (voice.message != null) S.calls.voiceBriefingStopped else S.calls.disconnecting
                        voice.activity == VoiceBriefingActivity.AUTHORIZED -> S.calls.voiceBriefingAuthorized
                        voice.message != null -> S.calls.voiceBriefingStopped
                        else -> S.calls.voiceBriefingStart
                    })
                    Text(S.calls.voiceBriefingNote(phrase = VoiceBriefingAuthorization.PHRASE))
                    if (voice.assistantTranscript.isNotBlank()) Text("${profile.name}\n${voice.assistantTranscript}")
                    if (voice.ownerTranscript.isNotBlank() || voice.ownerPartial.isNotBlank())
                        Text("${S.calls.recordBrief}\n${voice.ownerTranscript}\n${voice.ownerPartial}")
                    (detail ?: voice.message?.display())?.let { Text(it) }
                }
            },
            confirmButton = {
                TextButton(onClick = { cancel(); open = false }, modifier = Modifier.testTag("call-voice-cancel")) {
                    Text(if (voice.active || starting) S.calls.cancel else S.design.back)
                }
            },
            modifier = Modifier.testTag("call-voice-briefing"),
        )
    }
    return VoiceBriefingLauncher(starting || voice.active) { number, simId, simLabel ->
        if (!currentAllowed || starting || voice.active) return@VoiceBriefingLauncher
        open = true; detail = null; label = "$number · $simLabel"
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permission.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            val token = ++attempt
            val capturedFields = draft.snapshotFields()
            val capturedRevision = runtime.voiceProfiles.revision.value
            val capturedProfile = profile
            val key = "$number|${simId.orEmpty()}"
            val valid = {
                token == attempt && currentAllowed &&
                    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                    runtime.state.value.phase == CallPhase.IDLE && runtime.state.value.lockedDialRequestId == null &&
                    runtime.voiceProfiles.revision.value == capturedRevision &&
                    runtime.activeVoiceProfile() == capturedProfile &&
                    draft.snapshotFields() == capturedFields &&
                    CallPolicy.outgoingNumber(draft.number) == number &&
                    CallPolicy.chooseOutgoingSim(runtime.state.value.simOptions, draft.simOverride,
                        runtime.settings.state.value.defaultOutgoingSimId)?.id == simId
            }
            val initial = runCatching {
                if (listOf(draft.goal, draft.questions, draft.context, draft.constraints).all { it.isBlank() }) null
                else CallTaskBrief(draft.goal, draft.questions.lines().filter { it.isNotBlank() }, draft.context, draft.constraints,
                    draft.scene).validatedSnapshot()
            }
            if (initial.isFailure) {
                detail = S.calls.voiceBriefingIncomplete
            } else {
                starting = true
                scope.launch {
                    val credentials = try { withContext(Dispatchers.IO) { runtime.voiceProfiles.credentials(capturedProfile.id) } }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (_: Exception) { null }
                    if (token == attempt) starting = false
                    if (valid()) {
                        if (credentials == null) detail = S.calls.voiceBriefingConfigure
                        else controller.start(key, credentials,
                            LiveVoiceConfig(speaker = capturedProfile.speaker, model = capturedProfile.model), initial.getOrNull(), valid) { brief ->
                            if (valid()) {
                                draft.fill(number, if (brief.scene.isEmpty()) brief.copy(scene = draft.scene) else brief)
                                draft.simOverride = simId
                                open = false
                                currentAuthorized(CallTaskSubmission(number, simId, simLabel, capturedProfile.name, brief))
                            }
                        }
                    }
                }
            }
        }
    }
}
