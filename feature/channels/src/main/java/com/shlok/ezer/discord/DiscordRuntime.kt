package com.shlok.ezer.discord

import com.shlok.ezer.diag.EzerLog
import android.content.Context
import com.shlok.ezer.channel.ChannelLinkRuntime
import com.shlok.ezer.core.engine.channels.DiscordApi
import com.shlok.ezer.core.engine.channels.DiscordAuthException
import com.shlok.ezer.core.engine.channels.DiscordBotIdentity
import com.shlok.ezer.core.engine.channels.DiscordGateway
import com.shlok.ezer.core.engine.channels.DiscordMessage
import com.shlok.ezer.core.engine.run.ChannelPairing
import com.shlok.ezer.core.engine.net.NetProxy
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.contracts.AttachmentRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.channels

data class DiscordPairingSession(
    val code: String,
    val inviteUrl: String,
    val dmUrl: String,
)

class DiscordRuntime(
    context: Context,
    val store: DiscordStore = DiscordStore(context),
    client: OkHttpClient? = null,
) : ChannelLinkRuntime(context) {
    private val http = client ?: NetProxy.shared.client(
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS),
    )
    
    private val socketHttp = http.newBuilder().readTimeout(0, TimeUnit.SECONDS).pingInterval(30, TimeUnit.SECONDS).build()
    private val api = DiscordApi(http)
    private val gateway = DiscordGateway(socketHttp)

    override val channel = DiscordChannel(
        api = api,
        store = store,
        images = androidDiscordImages(context, api) { AttachmentRules.MAX_BYTES },
        imageDownloadLimit = { AttachmentRules.MAX_BYTES },
        imageFailureText = { S.channels.discordImageDownloadFailed },
        activeAsk = ::activeAsk,
        reportImageFailure = ::reportNotice,
    )

    val account: StateFlow<DiscordAccount?> = store.account

    override val service = DiscordService::class.java
    override val remoteUnlock = true
    override val title get() = S.design.discordTitle
    override fun canUnlock(peer: ChannelPeer) = store.canUnlock(peer)
    override val groups get() = store.groups

    override val tag = TAG
    override val sessionRestartMs = SESSION_RESTART_MS
    override fun isBound() = store.current() != null
    override fun isEnabled() = store.current()?.enabled == true
    override fun saveEnabled(enabled: Boolean) = store.setEnabled(enabled)
    override fun ownerPeer() = store.current()?.let { ChannelPeer(DiscordChannel.ID, it.ownerUserId, it.dmChannelId) }
    override fun clearBinding() = store.clear()
    override fun isRevoked(e: Exception) = e is DiscordAuthException

    
    @Volatile private var resume = DiscordGateway.ResumeState()
    override fun onMonitorStart() { resume = DiscordGateway.ResumeState() }

    override suspend fun runSession(connected: () -> Unit) {
        val account = store.current()?.takeIf { it.enabled } ?: return
        resume = gateway.runSession(api.getGatewayUrl(account.botToken), account.botToken, resume,
            includeGuilds = groupPolicy.value.allowGroupMentions) { event ->
            when (event) {
                is DiscordGateway.Event.Connected -> {
                    connected()
                    channel.replayPending()
                    try { channel.catchUp() } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { EzerLog.w(tag, "Discord catch-up failed", e) }
                }
                is DiscordGateway.Event.Message -> channel.handleIncoming(event.message)
            }
        }
    }

    suspend fun verifyBotToken(rawToken: String): DiscordBotIdentity = withContext(Dispatchers.IO) {
        api.verifyBot(rawToken)
    }

    fun generatePairingSession(identity: DiscordBotIdentity): DiscordPairingSession {
        val code = ChannelPairing.generate()
        return DiscordPairingSession(
            code = code,
            inviteUrl = DiscordApi.botInviteUrl(identity.application.id),
            dmUrl = DiscordApi.dmProfileUrl(identity.user.id),
        )
    }

    
    suspend fun awaitPairing(
        rawToken: String,
        identity: DiscordBotIdentity,
        code: String,
        confirmationText: String,
    ): DiscordAccount = withContext(Dispatchers.IO) {
        val token = DiscordApi.sanitizeToken(rawToken)
        val paired = CompletableDeferred<DiscordMessage>()
        val listener = launch {
            pairingSessions(token) { message ->
                if (ChannelPairing.matches(message.content, code)) paired.complete(message)
            }
        }
        val message = paired.await()
        listener.cancel()
        val account = DiscordAccount(
            botToken = token,
            botUserId = identity.user.id,
            botUsername = identity.user.username,
            botDisplayName = identity.user.displayLabel(),
            applicationId = identity.application.id,
            ownerUserId = message.author.id,
            ownerUsername = message.author.displayLabel(),
            dmChannelId = message.channelId,
            enabled = true,
        )
        stop()
        store.saveAccount(account)
        store.acknowledge(message.id, privateMessage = true)
        runCatching { api.sendMessage(token, message.channelId, confirmationText, message.id) }
        ensureRunning()
        account
    }

    private suspend fun pairingSessions(token: String, onMessage: (DiscordMessage) -> Unit) {
        var resume = DiscordGateway.ResumeState()
        while (currentCoroutineContext().isActive) {
            resume = gateway.runSession(api.getGatewayUrl(token), token, resume) { event ->
                if (event is DiscordGateway.Event.Message) onMessage(event.message)
            }
            delay(SESSION_RESTART_MS)
        }
    }

    suspend fun sendTestMessage(text: String) = withContext(Dispatchers.IO) {
        val account = checkNotNull(store.current()) { "Discord account not bound" }
        api.sendMessage(account.botToken, account.dmChannelId, text)
    }

    interface Owner {
        val discord: DiscordRuntime
    }

    companion object {
        fun of(context: Context): DiscordRuntime = (context.applicationContext as? Owner)?.discord
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement DiscordRuntime.Owner")

        private const val TAG = "EzerDiscord"
        private const val SESSION_RESTART_MS = 1_000L
    }
}
