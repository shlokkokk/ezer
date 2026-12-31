package com.shlok.ezer.calls

import com.shlok.ezer.calls.ui.CallSetupStep
import com.shlok.ezer.calls.ui.callSetupMissing
import com.shlok.ezer.calls.ui.readCallDeviceReadiness
import com.shlok.ezer.voice.cascade.CallUse
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val HELPER_WAIT_MS = 5_000L
private val RETRY_AFTER_MS = listOf(0L, 5_000L, 30_000L, 120_000L)

/** A phone call can use the voice that is chosen: its keys are there, and the models for each step too. */
internal fun CallRuntime.voiceReady(): Boolean =
    activeVoiceProfile().credentialsConfigured && !(standardCalls && cascade.blocker(CallUse.Phone) != null)

/** What is still to do before AI calls work; empty as well while they are turned off. */
internal fun CallRuntime.setupNeeds(): List<CallSetupStep> = settings.state.value.let { config ->
    if (!config.enabled) emptyList() else callSetupMissing(config, state.value, readCallDeviceReadiness(app), voiceReady())
}

/** How many steps are left before AI calls work, 0 while they are turned off. */
fun CallRuntime.setupStepsLeft(): Int = setupNeeds().size

/**
 * Whoever turned AI calls on wants them to work. Android drops a part of the setup at every restart, so it is done again when
 * phone control comes back and right before a call. One attempt can fail while the phone is still starting; it is repeated a few times.
 */
internal fun CallRuntime.restoreSetup() {
    restoring?.cancel()
    restoring = scope.launch {
        repeatUntil(RETRY_AFTER_MS, wanted = { shell != null && settings.state.value.enabled }, done = { armed }, attempt = { setUpAgain() })
    }
}

/** Tries after each of [waits] until it is [done] or not [wanted] any more. */
internal suspend fun repeatUntil(waits: List<Long>, wanted: () -> Boolean, done: () -> Boolean, attempt: suspend () -> Unit) {
    for (wait in waits) {
        delay(wait)
        if (!wanted() || done()) return
        attempt()
        if (done()) return
    }
}

/** For a call that is about to be made: waits a moment for phone control, then does what is missing. */
internal suspend fun CallRuntime.ensureSetup() {
    if (!settings.state.value.enabled || armed && shell != null) return
    if (shell == null) withTimeoutOrNull(HELPER_WAIT_MS) { state.first { it.shellConnected } }
    setUpAgain()
}

private suspend fun CallRuntime.setUpAgain() {
    if (shell == null || armed || configuring || work != null || !access.hasPhonePermissions() || liveCalls().isNotEmpty()) return
    prepare()
}
