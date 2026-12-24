package com.shlok.ezer.contracts

/**
 * The only place task notification channel ids are written. Android stores the user's mute and importance
 * choices under these strings, so changing one silently resets them.
 */
object TaskNotificationChannels {
    const val CHANNEL_PROGRESS = "task_progress"
    const val CHANNEL_RESULT = "task_result_v2"
    const val CHANNEL_ATTENTION = "task_attention"
    const val CHANNEL_COMPUTER = "computer_link"

    interface Owner {
        fun ensureTaskChannels()
    }
}
