package com.shlok.ezer.voicecall

import com.shlok.ezer.feature.voice.R
import com.shlok.ezer.core.frontdesk.DeskReport
import com.shlok.ezer.i18n.deskEventLine
import com.shlok.ezer.i18n.tr
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

fun voiceCallErrorText(error: VoiceCallError): String = tr(
    when (error) {
        VoiceCallError.Auth -> R.string.voicecall_error_auth
        VoiceCallError.ConnectTimeout -> R.string.voicecall_error_timeout
        VoiceCallError.Disconnected -> R.string.voicecall_error_disconnected
        VoiceCallError.RateLimited -> R.string.voicecall_error_rate_limited
        VoiceCallError.Provider -> R.string.voicecall_error_provider
        VoiceCallError.MicSilent -> R.string.voicecall_error_mic_silent
        VoiceCallError.AudioFocus -> R.string.voicecall_error_audio_focus
        VoiceCallError.Playback -> R.string.voicecall_error_playback
        VoiceCallError.Busy -> R.string.voicecall_error_busy
    },
)

fun voiceCallEndText(reason: EndReason, idleMinutes: Int = 0): String = when (reason) {
    EndReason.Hangup -> tr(R.string.voicecall_ended_hangup)
    EndReason.Notification -> tr(R.string.voicecall_ended_notification)
    EndReason.IncomingCall -> tr(R.string.voicecall_ended_incoming)
    EndReason.Idle -> tr(R.string.voicecall_ended_idle, idleMinutes)
    EndReason.Background -> tr(R.string.voicecall_ended_background)
}

const val VOICECALL_IDLE_CUE =
    "The call has been quiet for a while. In one short sentence, ask whether the user is still there " +
        "and say you will hang up soon if you hear nothing. Do not call any tool."

fun voiceCallStatusText(state: VoiceCallState): String = when (state) {
    VoiceCallState.Connecting -> tr(R.string.voicecall_status_connecting)
    VoiceCallState.MicCheck -> tr(R.string.voicecall_status_mic_check)
    is VoiceCallState.Active -> tr(R.string.voicecall_status_active)
    is VoiceCallState.Ended -> voiceCallEndText(state.reason, state.idleMinutes)
    is VoiceCallState.Failed -> voiceCallErrorText(state.error)
}

private const val VOICE_REPORT_MAX_CHARS = 1_800

fun deskReportSpeech(report: DeskReport): String =
    tr(R.string.voicecall_desk_report, report.title, deskEventLine(report.event).take(VOICE_REPORT_MAX_CHARS))

fun typedDeskResult(result: JsonObject): String =
    when ((result["status"] as? JsonPrimitive)?.content) {
        "started", "queued", "already_dispatched" -> tr(R.string.voicecall_task_running)
        else -> tr(R.string.voicecall_task_failed)
    }
