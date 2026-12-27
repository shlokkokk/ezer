package com.shlok.ezer.voicecall

import com.shlok.ezer.core.engine.frontdesk.DeskReport
import com.shlok.ezer.i18n.deskEventLine
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.voice

fun voiceCallErrorText(error: VoiceCallError): String = (when (error) {
        VoiceCallError.Auth -> S.voice.voicecallErrorAuth
        VoiceCallError.ConnectTimeout -> S.voice.voicecallErrorTimeout
        VoiceCallError.Disconnected -> S.voice.voicecallErrorDisconnected
        VoiceCallError.RateLimited -> S.voice.voicecallErrorRateLimited
        VoiceCallError.Provider -> S.voice.voicecallErrorProvider
        VoiceCallError.MicSilent -> S.voice.voicecallErrorMicSilent
        VoiceCallError.AudioFocus -> S.voice.voicecallErrorAudioFocus
        VoiceCallError.Playback -> S.voice.voicecallErrorPlayback
        VoiceCallError.Busy -> S.voice.voicecallErrorBusy
    })

fun voiceCallEndText(reason: EndReason, idleMinutes: Int = 0): String = when (reason) {
    EndReason.Hangup -> S.voice.voicecallEndedHangup
    EndReason.Notification -> S.voice.voicecallEndedNotification
    EndReason.IncomingCall -> S.voice.voicecallEndedIncoming
    EndReason.Idle -> S.voice.voicecallEndedIdle(minutes = idleMinutes)
    EndReason.Background -> S.voice.voicecallEndedBackground
}

const val VOICECALL_IDLE_CUE =
    "The call has been quiet for a while. In one short sentence, ask whether the user is still there " +
        "and say you will hang up soon if you hear nothing. Do not call any tool."

fun voiceCallStatusText(state: VoiceCallState): String = when (state) {
    VoiceCallState.Connecting -> S.voice.voicecallStatusConnecting
    VoiceCallState.MicCheck -> S.voice.voicecallStatusMicCheck
    is VoiceCallState.Active -> S.voice.voicecallStatusActive
    is VoiceCallState.Ended -> voiceCallEndText(state.reason, state.idleMinutes)
    is VoiceCallState.Failed -> voiceCallErrorText(state.error)
}

private const val VOICE_REPORT_MAX_CHARS = 1_800

fun deskReportSpeech(report: DeskReport): String =
    S.voice.voicecallDeskReport(title = report.title, result = deskEventLine(report.event).take(VOICE_REPORT_MAX_CHARS))

fun typedDeskResult(result: JsonObject): String =
    when ((result["status"] as? JsonPrimitive)?.content) {
        "started", "queued", "already_dispatched" -> S.voice.voicecallTaskRunning
        else -> S.voice.voicecallTaskFailed
    }
