package com.shlok.ezer.contracts

import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * Proof that a request to start a voice call comes from a button in Ezer.
 *
 * The main page is exported, so any app can send it an intent with [AppIntentExtras.EXTRA_OPEN_VOICE_CALL], and a call
 * turns on the microphone. The button puts a pass into its intent, and the main page starts the call only with that pass.
 * A pass works once and lives only in this process, so an intent the system delivers again later starts nothing.
 */
object OwnVoiceCallTap {
    private val pending = AtomicReference<String?>(null)

    fun newPass(): String = UUID.randomUUID().toString().also(pending::set)

    /** True once for the newest pass. A wrong pass does not use up the right one. */
    fun use(pass: String?): Boolean = pass != null && pass == pending.get() && pending.getAndSet(null) == pass
}
