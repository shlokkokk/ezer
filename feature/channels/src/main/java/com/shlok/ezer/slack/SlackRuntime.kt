package com.shlok.ezer.slack

import com.shlok.ezer.diag.EzerLog
import android.content.Context
import com.shlok.ezer.channel.ChannelConnectionState
import com.shlok.ezer.channel.ChannelLinkRuntime
import com.shlok.ezer.core.engine.channels.SlackApi
import com.shlok.ezer.core.engine.channels.SlackAuthException
import com.shlok.ezer.core.engine.channels.SlackBotIdentity
import com.shlok.ezer.core.engine.channels.SlackMessage
import com.shlok.ezer.core.engine.channels.SlackSocket
import com.shlok.ezer.core.engine.channels.SlackSocketDisabledException
import com.shlok.ezer.core.engine.run.ChannelPairing
import com.shlok.ezer.core.engine.net.NetProxy
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.contracts.AttachmentRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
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

data class SlackPairingSession(
    val code: String,
    val dmUrl: String,
)

class SlackRuntime(
    context: Context,
    val store: SlackStore = SlackStore(context),
    client: OkHttpClient? = null,
) : ChannelLinkRuntime(context) {
    private val http = client ?: NetProxy.shared.client(
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS),
    )
    
    private val socketHttp = http.newBuilder().readTimeout(0, TimeUnit.SECONDS).pingInterval(30, TimeUnit.SECONDS).build()
    private val api = SlackApi(http)
    private val socket = SlackSocket(socketHttp)

    override val channel = SlackChannel(
        api = api,
        store = store,
        images = androidSlackImages(context, api) { AttachmentRules.MAX_BYTES },
        imageDownloadLimit = { AttachmentRules.MAX_BYTES },
        imageFailureText = { S.channels.slackImageDownloadFailed },
        activeAsk = ::activeAsk,
        reportImageFailure = ::reportNotice,
    )

    val account: StateFlow<SlackAccount?> = store.account

    override val service = SlackService::class.java
    override val remoteUnlock = true
    override val title get() = S.design.slackTitle
    override fun canUnlock(peer: ChannelPeer) = store.canUnlock(peer)
    override val groups get() = store.groups

    override val tag = TAG
    override val sessionRestartMs = SESSION_RESTART_MS
    override fun isBound() = store.current() != null
    override fun isEnabled() = store.current()?.enabled == true
    override fun saveEnabled(enabled: Boolean) = store.setEnabled(enabled)
    override fun ownerPeer() = store.current()?.let { ChannelPeer(SlackChannel.ID, it.ownerUserId, it.dmChannelId) }
    override fun clearBinding() = store.clear()
    override fun isRevoked(e: Exception) = e is SlackAuthException
    override fun failureMessage(e: Exception) =
        if (e is SlackSocketDisabledException) SOCKET_DISABLED else super.failureMessage(e)

    override suspend fun runSession(connected: () -> Unit) {
        val account = store.current()?.takeIf { it.enabled } ?: return
        val catchUpFrom = store.catchUpCursor()
        coroutineScope {
            val wakeInbox = Channel<Unit>(Channel.CONFLATED)
            val inbox = launch {
                var replayPending = true
                for (signal in wakeInbox) {
                    if (replayPending) try { channel.catchUp(account, catchUpFrom) } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { EzerLog.w(tag, "Slack catch-up failed", e) }
                    channel.drainIncoming(account, replayPending)
                    replayPending = false
                }
            }
            try {
                socket.runSession(api.openSocketConnection(account.appToken),
                    includeMentions = groupPolicy.value.allowGroupMentions) { event ->
                    when (event) {
                        is SlackSocket.Event.Connected -> connected()
                        is SlackSocket.Event.Message -> channel.stageIncoming(event.message, account)
                    }
                    wakeInbox.trySend(Unit)
                }
            } finally {
                inbox.cancel()
            }
        }
    }

    suspend fun verifyTokens(rawBotToken: String, rawAppToken: String): SlackBotIdentity = withContext(Dispatchers.IO) {
        val identity = api.authTest(rawBotToken)
        api.openSocketConnection(rawAppToken)
        identity
    }

    fun generatePairingSession(identity: SlackBotIdentity): SlackPairingSession {
        val code = ChannelPairing.generate()
        return SlackPairingSession(
            code = code,
            dmUrl = SlackApi.dmDeepLink(identity.teamId, identity.userId),
        )
    }

    
    suspend fun awaitPairing(
        rawBotToken: String,
        rawAppToken: String,
        identity: SlackBotIdentity,
        code: String,
        confirmationText: String,
    ): SlackAccount = withContext(Dispatchers.IO) {
        val botToken = SlackApi.sanitizeToken(rawBotToken)
        val appToken = SlackApi.sanitizeToken(rawAppToken)
        val paired = CompletableDeferred<SlackMessage>()
        val listener = launch {
            pairingSessions(appToken) { message ->
                if (message.userId != identity.userId && ChannelPairing.matches(message.text, code)) paired.complete(message)
            }
        }
        val message = paired.await()
        listener.cancel()
        val account = SlackAccount(
            botToken = botToken,
            appToken = appToken,
            botUserId = identity.userId,
            botName = identity.user.ifBlank { "Ezer" },
            teamId = identity.teamId.ifBlank { message.teamId },
            teamName = identity.team,
            ownerUserId = message.userId,
            dmChannelId = message.channelId,
            enabled = true,
        )
        stop()
        store.saveAccount(account)
        store.acknowledge(message.eventId)
        runCatching { api.postMessage(botToken, message.channelId, confirmationText, message.threadTs) }
        ensureRunning()
        account
    }

    private suspend fun pairingSessions(appToken: String, onMessage: (SlackMessage) -> Unit) {
        while (currentCoroutineContext().isActive) {
            socket.runSession(api.openSocketConnection(appToken)) { event ->
                if (event is SlackSocket.Event.Message) onMessage(event.message)
            }
            delay(SESSION_RESTART_MS)
        }
    }

    suspend fun sendTestMessage(text: String) = withContext(Dispatchers.IO) {
        val account = checkNotNull(store.current()) { "Slack account not bound" }
        api.postMessage(account.botToken, account.dmChannelId, text)
    }

    interface Owner {
        val slack: SlackRuntime
    }

    companion object {
        fun of(context: Context): SlackRuntime = (context.applicationContext as? Owner)?.slack
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement SlackRuntime.Owner")

        private const val TAG = "EzerSlack"
        private const val SESSION_RESTART_MS = 1_000L
        
        const val SOCKET_DISABLED = "socket_mode_disabled"
    }
}
