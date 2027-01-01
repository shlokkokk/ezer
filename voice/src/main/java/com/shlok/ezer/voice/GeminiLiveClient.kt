package com.shlok.ezer.voice

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** Opens one conversation with Google's Live API. */
class GeminiLiveClient internal constructor(
    http: OkHttpClient,
    private val endpoint: String,
    private val connectTimeoutMs: Long = 10_000,
    private val timing: GeminiLiveTiming = GeminiLiveTiming(),
) {
    constructor(endpoint: String) : this(defaultHttp, endpoint)

    private val client = http.newBuilder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()

    /** Returns once the service has taken the settings, tools included. */
    suspend fun connect(credentials: LiveVoiceCredentials, config: LiveVoiceConfig): GeminiLiveSession {
        if (!credentials.valid) throw LiveVoiceException(LiveVoiceException.Kind.AUTH)
        val request = Request.Builder().url(GeminiLiveProtocol.url(endpoint)).header(GeminiLiveProtocol.KEY_HEADER, credentials.apiKey).build()
        val session = GeminiLiveSession(config, timing) { listener -> client.newWebSocket(request, listener) }
        try {
            session.open()
            return withTimeoutOrNull(connectTimeoutMs) { session.awaitReady(); session }
                ?: throw LiveVoiceException(LiveVoiceException.Kind.TIMEOUT)
        } catch (error: CancellationException) {
            session.abort(LiveVoiceException(LiveVoiceException.Kind.NETWORK))
            throw error
        } catch (error: Exception) {
            val safe = (error as? LiveVoiceException) ?: LiveVoiceException(LiveVoiceException.Kind.NETWORK)
            session.abort(safe)
            throw if (safe.kind == LiveVoiceException.Kind.NETWORK && session.droppedAtSetup) explained(credentials, config, safe) else safe
        }
    }

    private suspend fun explained(credentials: LiveVoiceCredentials, config: LiveVoiceConfig, error: LiveVoiceException): LiveVoiceException {
        val request = Request.Builder().url(GeminiLiveProtocol.keyCheckUrl(endpoint, config.model))
            .header(GeminiLiveProtocol.KEY_HEADER, credentials.apiKey).build()
        val code = try {
            withTimeoutOrNull(KEY_CHECK_MS) { runInterruptible(Dispatchers.IO) { client.newCall(request).execute().use { it.code } } }
        } catch (_: IOException) { null }
        return when (code) {
            400, 401, 403 -> LiveVoiceException(LiveVoiceException.Kind.AUTH, code.toLong())
            404 -> LiveVoiceException(LiveVoiceException.Kind.PROVIDER, code.toLong())
            429 -> LiveVoiceException(LiveVoiceException.Kind.RATE_LIMITED, code.toLong())
            else -> error
        }
    }

    private companion object {
        const val KEY_CHECK_MS = 5_000L
        val defaultHttp: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .pingInterval(15, TimeUnit.SECONDS)
            .build()
    }
}
