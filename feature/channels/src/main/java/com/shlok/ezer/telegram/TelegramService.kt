package com.shlok.ezer.telegram

import com.shlok.ezer.channel.ChannelKeepAliveService
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.channels

/** Keeps Telegram Bot API long-polling alive in the foreground; tasks run in TaskService. Lifecycle rules live in [ChannelKeepAliveService]. */
class TelegramService : ChannelKeepAliveService() {
    override val channelId = TelegramChannel.ID
    override val notificationId = NOTIFICATION_ID
    override val turnOffAction = ACTION_TURN_OFF
    override val title get() = S.channels.telegramNotifTitle
    override val body get() = S.channels.telegramNotifBody
    override val turnOff get() = S.channels.telegramTurnOff

    companion object {
        const val ACTION_TURN_OFF = "com.shlok.ezer.telegram.TURN_OFF"
        /** Distinct from McpService (30_001) and ChatGptSignInService (30_002). */
        internal const val NOTIFICATION_ID = 30_004
    }
}
