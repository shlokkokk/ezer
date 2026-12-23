package com.shlok.ezer.voice

import com.shlok.ezer.core.model.Pcm16
import com.shlok.ezer.core.model.ModelError
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request

internal interface LiveAsrProtocol {
    
    fun opening(): List<String>

    
    fun closing(): List<String>

    
    val packetGapMs: Long get() = 0

    
    fun read(message: String): LiveAsrUpdate
}

internal sealed interface LiveAsrUpdate {
    
    data object Started : LiveAsrUpdate

    
    data class Text(val stable: String, val tail: String) : LiveAsrUpdate

    
    data class Ended(val text: String? = null) : LiveAsrUpdate

    
    data object None : LiveAsrUpdate
}

internal class LiveAsrError(val code: String, val auth: Boolean = false) : IOException("ASR error $code")

internal interface LiveAsrSocket {
    
    val incoming: ReceiveChannel<String>
    fun sendText(text: String)
    fun sendAudio(pcm: ByteArray)
    fun close()
}

internal class LiveAsrTransport(private val client: OkHttpClient = streamingAsrHttp) {
    suspend fun connect(url: String, headers: Map<String, String> = emptyMap()): LiveAsrSocket {
        val request = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        val socket = openAsrWebSocket(client, request, 64, fromText = { it }, fromBytes = { it.utf8() }, size = String::length)
        return object : LiveAsrSocket {
            override val incoming = socket.incoming
            override fun sendText(text: String) = socket.sendText(text)
            override fun sendAudio(pcm: ByteArray) = socket.sendBinary(pcm)
            override fun close() = socket.close()
        }
    }
}

// funAsrName is the exact wire value the FunASR server expects, kept as escapes.
enum class AsrLanguage(val code: String, val funAsrName: String) {
    Auto("", ""),
    Chinese("zh", "\u4e2d\u6587"),
    English("en", "\u82f1\u6587"),
    Japanese("ja", "\u65e5\u6587"),
    Cantonese("yue", "\u7ca4\u8bed"),
    Korean("ko", "\u97e9\u6587"),
    ;

    companion object {
        
        fun of(code: String?): AsrLanguage = entries.firstOrNull { it.code == code } ?: Auto
    }
}

internal fun joinAsr(parts: List<String>): String = parts.filter(String::isNotEmpty).fold("") { acc, s ->
    if (acc.isNotEmpty() && (acc.last().isLetterOrDigit() || acc.last() in ".,!?;:") && acc.last().code < 128 && s.first().isLetterOrDigit() && s.first().code < 128) "$acc $s" else acc + s
}

internal class LiveSpeech(
    recorder: StreamingRecorder,
    protocol: LiveAsrProtocol,
    connect: suspend () -> LiveAsrSocket,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    connectTimeoutMs: Long = 10_000,
    finalTimeoutMs: Long = 10_000,
    packetSamples: Int = PACKET_SAMPLES,
) : SpeechSession by StreamingAsrSession(
    recorder, LiveAsrStream(protocol, connect, packetSamples), scope, connectTimeoutMs, finalTimeoutMs, unlimited = true,
) {
    companion object {
        
        const val PACKET_SAMPLES = 1600
    }
}

private class LiveAsrStream(
    private val protocol: LiveAsrProtocol,
    private val connector: suspend () -> LiveAsrSocket,
    override val packetSamples: Int,
) : AsrStream {
    private var socket: LiveAsrSocket? = null
    private var text = LiveAsrUpdate.Text("", "")
    override val packetGapMs get() = protocol.packetGapMs
    override val invalidResponse = "Invalid ASR response"

    override fun serviceError(e: Exception): ModelError? =
        (e as? LiveAsrError)?.let { if (it.auth) ModelError.Auth() else ModelError.BadResponse("ASR error ${it.code}") }

    override suspend fun connect() { socket = connector() }
    override fun open() { protocol.opening().forEach(socket!!::sendText) }

    override suspend fun awaitStart(partial: (String, String) -> Unit): String? {
        while (true) {
            when (val u = protocol.read(socket!!.incoming.receive())) {
                LiveAsrUpdate.Started -> return null
                is LiveAsrUpdate.Text -> text = u
                is LiveAsrUpdate.Ended -> throw IOException("ASR ended before start")
                LiveAsrUpdate.None -> Unit
            }
        }
    }

    override suspend fun awaitFinal(partial: (String, String) -> Unit): String {
        for (message in socket!!.incoming) {
            when (val u = protocol.read(message)) {
                is LiveAsrUpdate.Text -> if (u != text) {
                    text = u
                    if (u.stable.isNotEmpty() || u.tail.isNotEmpty()) partial(u.stable, u.tail)
                }
                is LiveAsrUpdate.Ended -> return (u.text ?: joinAsr(listOf(text.stable, text.tail))).trim()
                LiveAsrUpdate.Started, LiveAsrUpdate.None -> Unit
            }
        }
        throw IOException("ASR closed before final result")
    }

    override fun sendAudio(pcm: ShortArray, count: Int, last: Boolean) = socket!!.sendAudio(Pcm16.toBytes(pcm, count))
    override fun endAudio() { protocol.closing().forEach(socket!!::sendText) }
    override fun close() { socket?.close() }
}

internal suspend fun probeLiveAsr(protocol: LiveAsrProtocol, connect: suspend () -> LiveAsrSocket, timeoutMs: Long = 8_000) {
    withTimeout(timeoutMs) {
        val socket = connect()
        try {
            protocol.opening().forEach(socket::sendText)
            for (message in socket.incoming) {
                when (protocol.read(message)) {
                    LiveAsrUpdate.Started -> {
                        runCatching { protocol.closing().forEach(socket::sendText) }
                        return@withTimeout
                    }
                    is LiveAsrUpdate.Ended -> throw IOException("ASR ended before start")
                    else -> Unit
                }
            }
            throw IOException("ASR closed during probe")
        } finally { socket.close() }
    }
}
