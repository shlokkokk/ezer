package com.shlok.ezer.calls

internal fun CallRuntime.askAudioCheckOnce(callId: String) {
    if (settings.claimAudioCheck()) notifications.audioCheck(callId)
}

fun CallRuntime.answerAudioCheck(ok: Boolean) {
    if (!ok) runCatching { synchronized(settings) { settings.save(settings.state.value.copy(autoAnswer = false, audioCheckFailed = true)) } }
    notifications.audioCheckAnswered(turnedOff = !ok)
}
