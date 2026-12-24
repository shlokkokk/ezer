package com.shlok.ezer.calls.ui

/** The pages below "AI phone calls". The search in the settings asks for one, and the calls page opens there. */
enum class CallPlace(internal val own: Boolean = false) {
    Voice(own = true), Rules(own = true), Templates(own = true), Persona(own = true), Preferences, Checklist, Audio;

    /** The calls page that opens next starts here, with the pages above it below. */
    fun ask() { asked = this }

    companion object {
        private var asked: CallPlace? = null

        internal fun take(): CallPlace? = asked.also { asked = null }
    }
}
