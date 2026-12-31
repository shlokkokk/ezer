package com.shlok.ezer.calls.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.shlok.ezer.calls.CallConfig
import com.shlok.ezer.calls.CallRuntimeState
import com.shlok.ezer.calls.CallVoiceStage
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.IconTile
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerCard
import com.shlok.ezer.ui.components.PageIntro
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.components.Page
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.calls

/** What an AI phone call needs on this phone, in the order a person sets it up. */
internal enum class CallSetupStep(/** For the model, which tells the user in their language. */ val model: String) {
    Voice("a voice for calls with its models"),
    Phone("phone permission, call notifications and call access"),
    Helper("phone control is not connected"),
    Audio("the sound check failed"),
    Standby("permission to stay ready in the background"),
}

/** The steps still to do; standby only counts once auto-answer is wanted. */
internal fun callSetupMissing(
    config: CallConfig, state: CallRuntimeState, device: CallDeviceReadiness, voiceReady: Boolean,
): List<CallSetupStep> = CallSetupStep.entries.filter { step ->
    when (step) {
        CallSetupStep.Voice -> !voiceReady
        // Android forgets the call-companion setup on every restart, so it is redone after one.
        CallSetupStep.Phone -> !config.enabled || !device.phoneAllowed || !device.callNotificationsAllowed ||
            !state.prepared
        CallSetupStep.Helper -> !state.shellConnected
        CallSetupStep.Audio -> config.audioCheckFailed
        CallSetupStep.Standby -> config.autoAnswer &&
            (!device.standbyNotificationsAllowed || device.batteryPolicy == CallBatteryPolicy.Restricted)
    }
}

internal fun callBackgroundStandbyNote(state: CallRuntimeState, lockScreenNote: String): String = listOfNotNull(
    state.backgroundStandbyBlockedReason?.takeIf { !state.backgroundStandbyStarting }?.display(),
    lockScreenNote,
).joinToString("\n")

private fun CallSetupStep.icon() = when (this) {
    CallSetupStep.Voice -> EzerIcons.Mic
    CallSetupStep.Phone -> EzerIcons.Phone
    CallSetupStep.Helper -> EzerIcons.Link
    CallSetupStep.Audio -> EzerIcons.Sound
    CallSetupStep.Standby -> EzerIcons.Shield
}

private fun CallSetupStep.title(): String = when (this) {
    CallSetupStep.Voice -> S.calls.stepVoice
    CallSetupStep.Phone -> S.calls.stepPhone
    CallSetupStep.Helper -> S.calls.helperName
    CallSetupStep.Audio -> S.calls.audioTitle
    CallSetupStep.Standby -> S.calls.stepStandby
}

/** Top of the receive and call tabs: ready, or how many steps are left, one tap from the checklist. */
@Composable
internal fun CallReadyCard(missing: List<CallSetupStep>, config: CallConfig, standby: Boolean, onOpen: () -> Unit) {
    val c = EzerTheme.colors
    val done = missing.isEmpty()
    EzerCard(Modifier.padding(bottom = 10.dp).testTag("call-ready-card")) {
        Row(
            Modifier.fillMaxWidth().background(if (done) c.surface else c.warnSoft).padding(horizontal = EzerTheme.rowInset, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            if (done) IconTile(EzerIcons.Check, TileTone.Ok)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    if (done) S.calls.readyTitle else S.calls.readyMissing(count = missing.size),
                    style = EzerType.Title, color = if (done) c.ink else c.warn,
                )
                Text(
                    when {
                        !done -> missing.map { step ->
                            (if (step == CallSetupStep.Voice) S.calls.stepVoiceMissing else step.title())
                        }.joinToString(" · ")
                        standby -> S.calls.readyStandby(seconds = config.autoAnswerDelaySeconds)
                        else -> S.calls.readyManual
                    },
                    style = EzerType.Caption, color = c.ink2,
                )
            }
            EzerButton(
                if (done) S.calls.readyView else S.calls.readyFinish, onOpen,
                Modifier.testTag("call-ready-open"), kind = if (done) ButtonKind.Tonal else ButtonKind.Primary, size = ButtonSize.Small,
            )
        }
    }
}

/** ⑬: every step in one list; each undone step has its own button. */
@Composable
internal fun CallChecklistPage(
    missing: List<CallSetupStep>, config: CallConfig, state: CallRuntimeState, device: CallDeviceControls,
    voiceSummary: String, canConfigure: Boolean, canStartStandby: Boolean,
    onBack: () -> Unit, onVoice: () -> Unit, onPrepare: () -> Unit, onHelper: () -> Unit,
    onStartStandby: () -> Unit, onAudio: () -> Unit = {},
) {
    val checks = device.readiness
    Page(S.calls.checklistTitle, onBack) {
        PageIntro(S.calls.checklistLead)
        GroupCard(Modifier.testTag("call-checklist")) {
            CallSetupStep.entries.filter { it != CallSetupStep.Audio || it in missing }.forEachIndexed { index, step ->
                val todo = step in missing
                val subtitle = when (step) {
                    CallSetupStep.Voice -> if (todo) S.calls.stepVoiceMissing else voiceSummary
                    CallSetupStep.Phone -> S.calls.stepPhoneSub
                    CallSetupStep.Helper -> S.calls.stepHelperSub
                    CallSetupStep.Audio -> S.calls.stepAudioSub
                    CallSetupStep.Standby -> S.calls.stepStandbySub
                }
                val action: (() -> Unit)? = when (step) {
                    CallSetupStep.Voice -> onVoice
                    CallSetupStep.Phone -> when {
                        !checks.phoneAllowed -> device.phoneAction
                        !checks.callNotificationsAllowed -> device.notificationAction
                        todo -> onPrepare
                        else -> null
                    }
                    CallSetupStep.Helper -> onHelper
                    CallSetupStep.Audio -> onAudio
                    CallSetupStep.Standby -> when {
                        !checks.standbyNotificationsAllowed -> device.notificationAction
                        checks.batteryPolicy == CallBatteryPolicy.Restricted -> device.batteryAction
                        else -> null
                    }
                }?.takeIf { canConfigure }
                val label = when {
                    !todo -> if (step == CallSetupStep.Voice) S.calls.stepChange else null
                    else -> S.calls.stepGo
                }
                ListRow(
                    step.icon(), step.title(), subtitle,
                    first = index == 0, tone = if (todo) TileTone.Warn else TileTone.Ok,
                    modifier = Modifier.testTag("call-step-" + step.name.lowercase()),
                ) {
                    if (label != null && action != null) EzerButton(
                        label, action, Modifier.testTag("call-step-" + step.name.lowercase() + "-go"),
                        kind = if (todo) ButtonKind.Primary else ButtonKind.Tonal, size = ButtonSize.Small,
                    )
                }
            }
        }
        if (config.enabled) {
            GroupLabel(S.calls.backgroundSettings)
            val bgNote = callBackgroundStandbyNote(state, S.calls.backgroundLockScreenNote)
            GroupCard(note = bgNote) {
                if (config.autoAnswer) CallBackgroundStandbyRow(config, state, canStartStandby, onStartStandby)
            }
        }
    }
}

/** ⑫: three cells, the lit one is what Ezer is doing now, so a pause never looks like a hang. */
@Composable
internal fun CallVoiceStageRow(stage: CallVoiceStage, modifier: Modifier = Modifier) {
    val c = EzerTheme.colors
    val now = S.calls.stageNow(stage = stage.label())
    Row(modifier.testTag("call-voice-stage").semantics(mergeDescendants = true) { contentDescription = now },
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        CallVoiceStage.entries.forEach { s ->
            val lit = s == stage
            Text(
                s.label(),
                Modifier.background(if (lit) c.okSoft else c.fill, EzerShapes.Pill).padding(horizontal = 10.dp, vertical = 3.dp)
                    .then(if (lit) Modifier.testTag("call-voice-stage-now") else Modifier),
                style = EzerType.Caption, color = if (lit) c.ok else c.ink3,
            )
        }
    }
}

private fun CallVoiceStage.label(): String = when (this) {
    CallVoiceStage.Listening -> S.calls.stageListen
    CallVoiceStage.Thinking -> S.calls.stageThink
    CallVoiceStage.Speaking -> S.calls.stageSpeak
}
