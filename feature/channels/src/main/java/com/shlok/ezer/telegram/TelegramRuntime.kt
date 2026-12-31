package com.shlok.ezer.telegram

import android.content.Context
import com.shlok.ezer.channel.ChannelLinkRuntime
import com.shlok.ezer.core.engine.channels.TelegramAccount
import com.shlok.ezer.core.engine.channels.TelegramApi
import com.shlok.ezer.core.engine.channels.TelegramApiException
import com.shlok.ezer.core.engine.channels.TelegramBotInfo
import com.shlok.ezer.core.engine.channels.isRevokedToken
import com.shlok.ezer.core.engine.run.ChannelPairing
import com.shlok.ezer.core.engine.net.NetProxy
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.contracts.AttachmentRules
import com.shlok.ezer.task.TaskService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.channels

/**
 * Single-account, private-DM Telegram bot runtime. Foreground keep-alive runs in [TelegramService];
 * task scheduling and execution run through [TaskService].
 */
class TelegramRuntime(
    context: Context,
    val store: TelegramStore,
    client: OkHttpClient? = null,
) : ChannelLinkRuntime(context) {
    private val http = client ?: NetProxy.shared.client(
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS),
    )
    private val api = TelegramApi(http)

    override val channel = TelegramChannel(
        store,
        api,
        activeAsk = ::activeAsk,
        imageFiles = androidTelegramImages(context, api) { AttachmentRules.MAX_BYTES },
        imageFailureText = { S.channels.telegramImageReceiveFailed },
        reportImageFailure = ::reportNotice,
    )

    override val service = TelegramService::class.java
    override val remoteUnlock = true
    override val title get() = S.design.telegramTitle
    override fun canUnlock(peer: ChannelPeer) = store.canUnlock(peer)
    override val groups get() = store.groups
    fun acknowledge(messageId: String) = store.acknowledge(messageId)

    override val tag = TAG
    override fun isBound() = store.account() != null
    override fun isEnabled() = store.enabled() && store.account() != null
    override fun saveEnabled(enabled: Boolean) = store.setEnabled(enabled)
    override fun ownerPeer() = store.account()?.let { ChannelPeer(TelegramChannel.ID, it.ownerUserId.toString(), "") }
    override fun clearBinding() = store.clear()
    override fun ownerDeliveryPeer() = store.account()?.let(store::messagePeer)
    override fun isRevoked(e: Exception) = e.isRevokedToken()

    @Volatile private var verifiedConnection = false

    override fun onMonitorStart() {
        verifiedConnection = false
    }

    override suspend fun runSession(connected: () -> Unit) {
        val timeout = if (verifiedConnection) TelegramApi.DEFAULT_POLL_TIMEOUT_SEC else 0
        if (channel.pollOnce(timeout) != null) {
            verifiedConnection = true
            connected()
        }
    }

    override suspend fun onSessionFailure(e: Exception) {
        verifiedConnection = false
        if (e is TelegramApiException && e.code == 409) {
            val token = store.account()?.botToken
            if (token != null) runCatching { api.deleteWebhook(token) }
        }
    }

    suspend fun verifyBotToken(rawToken: String): TelegramBotInfo = withContext(Dispatchers.IO) {
        val token = TelegramApi.sanitizeToken(rawToken)
        require(TelegramApi.isValidTokenFormat(token)) { "Invalid Telegram bot token format" }
        val info = api.getMe(token)
        runCatching { api.deleteWebhook(token) }
        info
    }

    fun generatePairCode(): String = ChannelPairing.generate(ChannelPairing.TELEGRAM_CODE_LENGTH)

    suspend fun awaitPairing(
        rawToken: String,
        botInfo: TelegramBotInfo,
        pairCode: String,
        welcomeMessage: String,
    ): TelegramAccount = withContext(Dispatchers.IO) {
        val token = TelegramApi.sanitizeToken(rawToken)
        var offset = store.offset()
        while (currentCoroutineContext().isActive) {
            val updates = api.getUpdatesCancellable(token, offset, timeoutSeconds = 20)
            for (u in updates) {
                if (u.updateId + 1 > offset) offset = u.updateId + 1
                val msg = u.message ?: continue
                if (msg.chat.type != "private") continue
                val sender = msg.from ?: continue
                if (sender.isBot) continue
                val payload = ChannelPairing.startPayload(msg.userText()) ?: continue
                if (payload != pairCode) continue

                val account = TelegramAccount(
                    botToken = token,
                    botId = botInfo.id,
                    botUsername = botInfo.username,
                    botName = botInfo.firstName,
                    ownerUserId = sender.id,
                    ownerChatId = msg.chat.id,
                    ownerUsername = sender.username,
                    ownerDisplayName = sender.displayName(),
                )
                stop()
                store.saveAccount(account, initialOffset = offset)
                store.setEnabled(true)
                runCatching { api.sendMessage(token, msg.chat.id, welcomeMessage) }
                ensureRunning()
                return@withContext account
            }
        }
        throw CancellationException("Pairing cancelled")
    }

    suspend fun sendTestMessage(text: String) = withContext(Dispatchers.IO) {
        val account = checkNotNull(store.account()) { "Telegram not paired" }
        api.sendMessage(account.botToken, account.ownerChatId, text)
    }

    interface Owner {
        val telegram: TelegramRuntime
    }

    companion object {
        fun of(context: Context): TelegramRuntime = (context.applicationContext as? Owner)?.telegram
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement TelegramRuntime.Owner")

        private const val TAG = "EzerTelegram"
    }
}
