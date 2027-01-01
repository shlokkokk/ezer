package com.shlok.ezer.contracts

/** Extras the main page reads from its intent. */
object AppIntentExtras {
    const val EXTRA_OPEN_TEACH = "open_teach"
    const val EXTRA_OPEN_CONVERSATION = "open_conversation"
    const val EXTRA_DRAFT_TEXT = "draft_text"
    const val EXTRA_NEW_CHAT = "new_chat"
    const val EXTRA_OPEN_CALLS = "open_calls"
    const val EXTRA_CALL_HISTORY_ID = "call_history_id"
    const val EXTRA_OPEN_CALL_STANDBY = "open_call_standby"
    const val EXTRA_TEACH_GOAL = "teach_goal"
    /** Only works together with [EXTRA_VOICE_CALL_PASS], see [OwnVoiceCallTap]. */
    const val EXTRA_OPEN_VOICE_CALL = "open_voice_call"
    const val EXTRA_VOICE_CALL_PASS = "voice_call_pass"
    const val EXTRA_OPEN_CAPSULE_SETTINGS = "open_capsule_settings"
    const val EXTRA_OPEN_UPDATE = "open_update"
}
