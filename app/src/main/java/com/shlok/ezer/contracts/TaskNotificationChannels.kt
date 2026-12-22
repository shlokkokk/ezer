package com.shlok.ezer.contracts

object TaskNotificationChannels {
    const val CHANNEL_PROGRESS = "task_progress"
    const val CHANNEL_RESULT = "task_result"
    const val CHANNEL_ATTENTION = "task_attention"
    const val CHANNEL_COMPUTER = "task_computer"

    interface Owner {
        fun ensureTaskChannels()
    }
}
