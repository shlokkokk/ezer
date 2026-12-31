package com.shlok.ezer.voice

import com.shlok.ezer.core.engine.model.Pcm16
import com.shlok.ezer.voice.LiveVoiceProtocol.string
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

class LiveVoiceCredentials(apiKey: String = "") {
    val apiKey = apiKey.trim()

    /** Safe to send as an HTTP header value. */
    val valid: Boolean get() = apiKey.isNotEmpty() && apiKey.length <= 1024 && apiKey.all { it in '!'..'~' }

    override fun toString(): String = "LiveVoiceCredentials(redacted)"
}

/** The error text intentionally excludes credentials, response bodies, and transcripts. */
class LiveVoiceException(val kind: Kind, val code: Long? = null) :
    IOException("Realtime voice: ${kind.name.lowercase()}${code?.let { " ($it)" }.orEmpty()}") {
    enum class Kind { AUTH, RATE_LIMITED, TIMEOUT, NETWORK, PROTOCOL, PROVIDER, BACKPRESSURE }
}

sealed interface LiveVoiceEvent {
    /** PCM s16le, mono, 24 kHz. */
    data class Audio(val pcm: ByteArray, val itemId: String? = null, val contentIndex: Int = 0) : LiveVoiceEvent
    data object UserSpeaking : LiveVoiceEvent
    data class UserTranscript(
        val text: String,
        val isFinal: Boolean,
        /** Only a complete, non-blank provider final can authorize call control. */
        val isCompleteFinal: Boolean = isFinal,
        /** A late identified final is history, never control of the current speaking turn. */
        val isCurrentTurn: Boolean = true,
        /** Earlier captured instructions have not received a final or failure yet. */
        val hasUnresolvedPriorTurn: Boolean = false,
    ) : LiveVoiceEvent
    data object UserSpeechEnded : LiveVoiceEvent
    /** Provider observations only; these do not start, stop, or retry a turn. */
    data object InputAudioCommitted : LiveVoiceEvent
    data object UserTranscriptionEmpty : LiveVoiceEvent
    data object UserTranscriptionFailed : LiveVoiceEvent
    /** An earlier item failed after a new turn began; it does not end the current turn. */
    data object PriorUserTranscriptionFailed : LiveVoiceEvent
    data object AssistantAudioStarted : LiveVoiceEvent
    data object AssistantAudioEnded : LiveVoiceEvent
    data object AssistantInterrupted : LiveVoiceEvent
    data class AssistantTranscript(val delta: String) : LiveVoiceEvent
    data object AssistantTextEnded : LiveVoiceEvent
    /** Only an enabled, validated tool call can reach the phone bridge. */
    data class FunctionCall(val callId: String, val name: String, val arguments: JsonObject) : LiveVoiceEvent
    data class Failed(val error: LiveVoiceException) : LiveVoiceEvent
    data object Closed : LiveVoiceEvent
}

/** Opens one session and never retries it automatically. */
class LiveVoiceClient internal constructor(
    http: OkHttpClient,
    private val endpoint: String,
    private val connectTimeoutMs: Long = 10_000,
    private val closeTimeoutMs: Long = 3_000,
    private val noticeMatchTimeoutMs: Long = 15_000,
) {
    constructor() : this(defaultHttp, OpenAiCallProtocol.ENDPOINT)
    constructor(endpoint: String) : this(defaultHttp, endpoint)

    private val client = http.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).build()

    /** Returns after the server acknowledges the session configuration, tools included. */
    suspend fun connect(
        credentials: LiveVoiceCredentials,
        config: LiveVoiceConfig = LiveVoiceConfig(),
    ): LiveVoiceSession {
        if (!credentials.valid) throw LiveVoiceException(LiveVoiceException.Kind.AUTH)
        val url = OpenAiCallProtocol.url(endpoint, config.model)
        val request = Request.Builder().url(url).header("Authorization", "Bearer " + credentials.apiKey).build()
        val transcription = OpenAiCallProtocol.transcriptionModel(url)
        val session = LiveVoiceSession(config, closeTimeoutMs, noticeMatchTimeoutMs, transcription)
        // Self-hosted servers (LocalAI) load their models before session.created.
        val timeoutMs = if (transcription == null) maxOf(connectTimeoutMs, 60_000) else connectTimeoutMs
        try {
            session.attach(client.newWebSocket(request, session.listener))
            return withTimeoutOrNull(timeoutMs) { session.awaitReady(); session }
                ?: throw LiveVoiceException(LiveVoiceException.Kind.TIMEOUT)
        } catch (error: CancellationException) {
            session.abort(LiveVoiceException(LiveVoiceException.Kind.NETWORK))
            throw error
        } catch (error: Exception) {
            val safe = (error as? LiveVoiceException) ?: LiveVoiceException(LiveVoiceException.Kind.NETWORK)
            session.abort(safe)
            throw safe
        }
    }

    companion object {
        const val INPUT_SAMPLE_RATE = LiveVoiceProtocol.INPUT_RATE
        const val OUTPUT_SAMPLE_RATE = LiveVoiceProtocol.OUTPUT_RATE
        const val INPUT_CHUNK_BYTES = LiveVoiceProtocol.CHUNK_BYTES

        private val defaultHttp = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .pingInterval(15, TimeUnit.SECONDS)
            .build()
    }
}

class LiveVoiceSession internal constructor(
    private val config: LiveVoiceConfig,
    private val closeTimeoutMs: Long,
    private val noticeMatchTimeoutMs: Long = 15_000,
    private val transcriptionModel: String? = OpenAiCallProtocol.TRANSCRIBE_MODEL,
) : CallRealtimeSession {
    private enum class Phase { CONNECTING, CREATING, CONFIGURING, ACTIVE, ENDING_SOCKET, ENDED }
    private var phase = Phase.CONNECTING
    private var socket: WebSocket? = null
    private var closeWatchdog: Job? = null
    private var sequence = 0L
    private val resampler = Pcm16.Upsampler16To24()
    override val playbackTruncation = CallPlaybackTruncation(::truncateAudio)
    override val playbackBufferBytes = LiveVoiceProtocol.OPENAI_MAX_PENDING_BYTES
    private var muted = false
    private class ToolBatch(val ids: List<String>)
    private class ToolCall(val batch: ToolBatch, val responseId: String?) {
        var result: JsonObject? = null
        var sent = false
    }
    // Never evict IDs: eviction would allow an old delivery to press the keys twice.
    private val toolCalls = LinkedHashMap<String, ToolCall>()
    private var currentUserItem: String? = null
    private var userTurnActive = false
    /** An anonymous turn was displaced before its final; settled once the turn after it settles. */
    private var unresolvedAnonymousTurn = false
    private class UserItemState {
        var started = false
        var ended = false
        var finalEmitted = false
        /** A later turn already settled; this one no longer holds back authorization. */
        var superseded = false
        val pending get() = started && !ended && !superseded
    }
    private val userItems = LinkedHashMap<String, UserItemState>()
    private var audioActive = false
    private var audioId: String? = null
    private val retiredResponseIds = LinkedHashSet<String>()
    private var lastResponseId: String? = null
    private val ready = CompletableDeferred<Unit>()
    private val closed = CompletableDeferred<Unit>()
    private val output = Channel<LiveVoiceEvent>(32)
    private val collecting = AtomicBoolean(false)
    @Volatile private var discardPending = false
    private var terminal: LiveVoiceEvent = LiveVoiceEvent.Closed

    /** Single consumer. Keep the collector responsive; overflowing the buffer ends the session. */
    override val events: Flow<LiveVoiceEvent> = flow {
        check(collecting.compareAndSet(false, true)) { "Realtime events have one consumer" }
        for (event in output) {
            if (discardPending || event is LiveVoiceEvent.FunctionCall && !canDeliverFunctionCall(event)) continue
            playbackTruncation.observe(event)
            emit(event)
        }
        emit(terminal)
    }

    internal val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) = opened(webSocket)
        override fun onMessage(webSocket: WebSocket, text: String) = received(text)
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = invalidFrame()
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = closing(webSocket, code)
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = socketClosed(code)
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val code = response?.code
            response?.close()
            val kind = when (code) {
                401, 403 -> LiveVoiceException.Kind.AUTH
                429 -> LiveVoiceException.Kind.RATE_LIMITED
                null -> LiveVoiceException.Kind.NETWORK
                else -> LiveVoiceException.Kind.PROVIDER
            }
            abort(LiveVoiceException(kind, code?.toLong()))
        }
    }

    internal suspend fun awaitReady() = ready.await()

    @Synchronized internal fun attach(webSocket: WebSocket) {
        if (phase == Phase.ENDED) webSocket.cancel() else socket = webSocket
    }

    @Synchronized private fun opened(webSocket: WebSocket) {
        if (phase != Phase.CONNECTING) { webSocket.cancel(); return }
        socket = webSocket
        phase = Phase.CREATING
    }

    /** Accepts raw 16 kHz mono PCM16 LE in real time, preferably exactly 640 bytes per 20 ms. */
    @Synchronized override fun sendPcm16(bytes: ByteArray, byteCount: Int): Boolean {
        if (phase != Phase.ACTIVE || muted || byteCount !in 2..LiveVoiceProtocol.MAX_INPUT_BYTES ||
            byteCount > bytes.size || byteCount % 2 != 0) return false
        val converted = resampler.convert(bytes, byteCount)
        if (converted.isEmpty()) return true
        return send(LiveVoiceProtocol.audio(nextId(), converted, converted.size))
    }

    @Synchronized private fun truncateAudio(itemId: String, contentIndex: Int, playedMs: Int): Boolean =
        phase == Phase.ACTIVE && send(OpenAiCallProtocol.truncate(itemId, contentIndex, playedMs))

    /** Call after phone audio is ready; no greeting is sent by connect(). */
    @Synchronized override fun sendGreeting(text: String): Boolean {
        if (phase != Phase.ACTIVE || text.isBlank() || text.length > 1024) return false
        return replies.ask(OpenAiCallProtocol.greeting(text))
    }

    @Synchronized override fun sendNotice(text: String, ended: (spoken: Boolean) -> Unit): Boolean {
        if (phase != Phase.ACTIVE || text.isBlank() || text.length > LiveVoiceProtocol.MAX_TOOL_RESULT_CHARS) return false
        val id = "ezer_notice_${UUID.randomUUID()}"
        val sent = replies.ask(OpenAiCallProtocol.greeting(text, id), id)
        if (sent) trackNotice(id, ended)
        return sent
    }

    
    @Synchronized override fun sendCue(text: String, ended: (spoken: Boolean) -> Unit): Boolean {
        if (phase != Phase.ACTIVE || text.isBlank() || text.length > LiveVoiceProtocol.MAX_TOOL_RESULT_CHARS) return false
        val id = "ezer_notice_${UUID.randomUUID()}"
        if (!send(OpenAiCallProtocol.systemNote(text)) || !replies.ask(OpenAiCallProtocol.respond(id), id)) return false
        trackNotice(id, ended)
        return true
    }

    
    @Synchronized override fun sendContext(text: String): Boolean {
        if (phase != Phase.ACTIVE || text.isBlank() || text.length > LiveVoiceProtocol.MAX_TOOL_RESULT_CHARS) return false
        return send(OpenAiCallProtocol.systemNote(text))
    }

    
    private class PendingNotice(val id: String, val ended: (Boolean) -> Unit) {
        var responseId: String? = null
        var playing = false
        var timeout: Job? = null
        var lastProgressNanos = System.nanoTime()
    }
    private val notices = ArrayDeque<PendingNotice>()
    private val replies = ReplyRequests(::send)

    private fun trackNotice(id: String, ended: (Boolean) -> Unit) {
        val pending = PendingNotice(id, ended)
        notices.addLast(pending)
        pending.timeout = cleanupScope.launch {
            while (true) {
                delay(noticeMatchTimeoutMs)
                synchronized(this@LiveVoiceSession) {
                    if (pending !in notices) return@launch
                    if ((System.nanoTime() - pending.lastProgressNanos) / 1_000_000 >= noticeMatchTimeoutMs) {
                        finishNotice(pending, false)
                        return@launch
                    }
                }
            }
        }
    }

    private fun bindNotice(requestId: String?, responseId: String?) {
        if (requestId == null || responseId == null) return
        val pending = notices.firstOrNull { it.id == requestId } ?: return
        if (pending.responseId != null && pending.responseId != responseId) return
        pending.responseId = responseId
        if (audioActive && audioId == responseId) noticeAudioStarted(responseId)
    }

    private fun noticeAudioStarted(responseId: String?) {
        if (responseId == null) return
        notices.firstOrNull { it.responseId == responseId }?.let {
            it.playing = true
            it.lastProgressNanos = System.nanoTime()
        }
    }

    private fun noticeResponseDone(responseId: String?, completed: Boolean) {
        if (responseId == null) return
        val pending = notices.firstOrNull { it.responseId == responseId } ?: return
        finishNotice(pending, completed && pending.playing)
    }

    private fun finishNotice(pending: PendingNotice, spoken: Boolean) {
        if (!notices.remove(pending)) return
        pending.timeout?.cancel()
        pending.ended(spoken)
    }

    
    private fun cutNotices() {
        while (notices.isNotEmpty()) finishNotice(notices.first(), false)
    }

    @Synchronized override fun setMuted(muted: Boolean): Boolean {
        if (phase != Phase.ACTIVE) return false
        this.muted = muted
        return true
    }

    /** Once per call ID. A provider batch is returned together after all its tools finish. */
    @Synchronized override fun sendToolResult(callId: String, result: JsonObject): Boolean {
        if (phase != Phase.ACTIVE || !(config.enablePhoneDtmf || config.agentTools) ||
            result.toString().length > LiveVoiceProtocol.MAX_TOOL_RESULT_CHARS) return false
        val call = toolCalls[callId] ?: return false
        if (call.result != null || call.sent) return false
        call.result = result
        return flushToolBatch(call.batch)
    }

    /** Stops local media immediately, then closes the socket; a watchdog cancels it if the server never answers. */
    @Synchronized override fun close() {
        if (phase == Phase.ENDED) return
        discardPending = true
        phase = Phase.ENDING_SOCKET
        if (socket?.close(1000, null) == true) armCloseWatchdog() else end(null, cancelSocket = true)
    }

    suspend fun awaitClosed() = closed.await()

    @Synchronized internal fun abort(error: LiveVoiceException) {
        end(if (discardPending) null else error, cancelSocket = true)
    }

    @Synchronized private fun invalidFrame() {
        if (phase == Phase.CREATING || phase == Phase.CONFIGURING || phase == Phase.ACTIVE) abort(LiveVoiceException(LiveVoiceException.Kind.PROTOCOL))
    }

    @Synchronized private fun received(text: String) {
        if (phase == Phase.ENDED || phase == Phase.ENDING_SOCKET) return
        val frame = LiveVoiceProtocol.parse(text, LiveVoiceProtocol.OPENAI_MAX_FRAME_CHARS)
        if (frame == null) { invalidFrame(); return }
        val type = when (val wireType = frame.string("type")) {
            "input_audio_buffer.speech_started" -> LiveVoiceProtocol.USER_STARTED
            "response.output_audio_transcript.delta" -> LiveVoiceProtocol.TEXT_DELTA
            "response.output_audio_transcript.done" -> LiveVoiceProtocol.TEXT_DONE
            else -> wireType
        }
        when (type) {
            LiveVoiceProtocol.SESSION_CREATED -> if (phase == Phase.CREATING) {
                phase = Phase.CONFIGURING
                send(OpenAiCallProtocol.configure(config, transcriptionModel))
            }
            LiveVoiceProtocol.SESSION_UPDATED -> if (phase == Phase.CONFIGURING) {
                // Only one update is outstanding. event_id may identify the server event itself.
                phase = Phase.ACTIVE
                ready.complete(Unit)
            }
            // A truncate racing a cancelled reply names an item the server already dropped; harmless.
            LiveVoiceProtocol.ERROR -> {
                val error = frame["error"] as? JsonObject
                if (error?.string("code") == "invalid_item_id" || replies.refused(error)) return
                abort(LiveVoiceException(OpenAiCallProtocol.errorKind(error), LiveVoiceProtocol.errorCode(frame)))
            }
        }
        if (phase != Phase.ACTIVE) return
        val responseId = frame.string("response_id")?.takeIf { it.isNotBlank() }
        when (type) {
            "response.created" -> {
                val response = frame["response"] as? JsonObject
                bindNotice((response?.get("metadata") as? JsonObject)?.string("ezer_notice_id"), response?.string("id"))
                acceptResponseIdentity(response?.string("id"))
            }
            "response.done" -> { handleOpenAiResponse(frame); if (phase == Phase.ACTIVE) replies.replyEnded { id -> notices.any { it.id == id } } }
            LiveVoiceProtocol.INPUT_AUDIO_COMMITTED -> {
                // LocalAI sends speech_started without item_id; the committed item names that same turn.
                val itemId = frame.string("item_id")?.takeIf { it.isNotBlank() }
                if (itemId != null && itemId !in userItems && currentUserItem == null && userTurnActive) {
                    userItem(itemId).started = true
                    currentUserItem = itemId
                }
                publish(LiveVoiceEvent.InputAudioCommitted)
            }
            LiveVoiceProtocol.USER_STARTED -> {
                val itemId = frame.string("item_id")?.takeIf { it.isNotBlank() }
                val item = itemId?.let(::userItem)
                if (item?.ended == true || item?.started == true) return
                item?.started = true
                if (currentUserItem == null && userTurnActive) {
                    if (item != null) {
                        // OpenAI dialect: speech_started (often without item_id) and the transcription start
                        // are two starts of the same turn; the identified one just names it (like committed).
                        currentUserItem = itemId
                        return
                    }
                    // An anonymous turn cannot be recovered by item identity once replaced. It holds back
                    // authorization until the turn after it settles (see settlePriorTurns), not for the session.
                    unresolvedAnonymousTurn = true
                }
                currentUserItem = itemId
                userTurnActive = true
                interruptAudio()
                publish(LiveVoiceEvent.UserSpeaking)
            }
            LiveVoiceProtocol.USER_COMPLETED -> {
                val itemId = frame.string("item_id")?.takeIf { it.isNotBlank() }
                val item = itemId?.let(::userItem)
                if (item?.finalEmitted == true) return
                val isCurrent = itemId == null || itemId == currentUserItem
                // Only the completed transcription carries text; streamed deltas are ignored on purpose.
                val transcript = asrText(frame).orEmpty()
                if (transcript.isNotBlank()) publish(LiveVoiceEvent.UserTranscript(
                    transcript.take(MAX_TRANSCRIPT_CHARS),
                    isFinal = true,
                    // A truncated transcript cannot authorize call control.
                    isCompleteFinal = transcript.length <= MAX_TRANSCRIPT_CHARS,
                    isCurrentTurn = isCurrent,
                    hasUnresolvedPriorTurn = unresolvedAnonymousTurn || userItems.any { (id, prior) ->
                        id != (itemId ?: currentUserItem) && prior.pending
                    },
                ))
                (item ?: currentUserItem?.let(userItems::get))?.let {
                    it.ended = true
                    it.finalEmitted = transcript.isNotBlank()
                }
                if (isCurrent) {
                    settlePriorTurns()
                    finishCurrentUser()
                    publish(LiveVoiceEvent.UserSpeechEnded)
                    if (transcript.isBlank()) publish(LiveVoiceEvent.UserTranscriptionEmpty)
                }
            }
            LiveVoiceProtocol.USER_FAILED -> {
                val itemId = frame.string("item_id")?.takeIf { it.isNotBlank() }
                val item = itemId?.let(::userItem)
                if (item?.ended == true) return
                (item ?: currentUserItem?.let(userItems::get))?.let { it.ended = true }
                if (itemId == null || itemId == currentUserItem) {
                    settlePriorTurns()
                    finishCurrentUser()
                    publish(LiveVoiceEvent.UserSpeechEnded)
                    publish(LiveVoiceEvent.UserTranscriptionFailed)
                } else {
                    publish(LiveVoiceEvent.PriorUserTranscriptionFailed)
                }
            }
            LiveVoiceProtocol.TEXT_DELTA -> if (!isRetiredResponse(responseId)) frame.string("delta")?.takeIf { it.isNotEmpty() }?.let {
                acceptResponseIdentity(responseId)
                publish(LiveVoiceEvent.AssistantTranscript(it))
            }
            LiveVoiceProtocol.TEXT_DONE -> if (!isRetiredResponse(responseId)) {
                acceptResponseIdentity(responseId)
                publish(LiveVoiceEvent.AssistantTextEnded)
            }
            LiveVoiceProtocol.AUDIO_STARTED -> if (!isRetiredResponse(responseId)) {
                acceptResponseIdentity(responseId)
                if (responseId != null && audioId != null && responseId != audioId) retireResponse(audioId)
                if (!audioActive || (responseId != null && responseId != audioId)) {
                    audioId = responseId
                    audioActive = true
                    noticeAudioStarted(responseId)
                    publish(LiveVoiceEvent.AssistantAudioStarted)
                }
            }
            LiveVoiceProtocol.AUDIO_DELTA -> {
                if (isRetiredResponse(responseId)) return
                val pcm = LiveVoiceProtocol.pcm(frame, LiveVoiceProtocol.OPENAI_MAX_OUTPUT_BYTES)
                    ?: run { invalidFrame(); return }
                if (pcm.isEmpty()) return
                acceptResponseIdentity(responseId)
                if (!audioActive) {
                    audioActive = true
                    publish(LiveVoiceEvent.AssistantAudioStarted)
                }
                if (responseId != null) {
                    if (audioId != null && responseId != audioId) retireResponse(audioId)
                    audioId = responseId
                }
                noticeAudioStarted(responseId)
                val itemId = frame.string("item_id")
                val index = (frame["content_index"] as? JsonPrimitive)?.intOrNull
                if (itemId.isNullOrBlank() || index == null || index < 0) { invalidFrame(); return }
                for (i in pcm.indices step LiveVoiceProtocol.MAX_OUTPUT_BYTES) {
                    publish(LiveVoiceEvent.Audio(pcm.copyOfRange(i, minOf(pcm.size, i + LiveVoiceProtocol.MAX_OUTPUT_BYTES)), itemId, index))
                }
            }
            LiveVoiceProtocol.AUDIO_DONE -> if (!isRetiredResponse(responseId)) {
                if (audioActive && (responseId == null || responseId == audioId || audioId == null)) {
                    audioActive = false
                    audioId = null
                    publish(LiveVoiceEvent.AssistantAudioEnded)
                }
            }
            LiveVoiceProtocol.CANCELED -> {
                // A late cancellation for an older response must not flush the replacement.
                val currentId = audioId
                if (responseId != null && (isRetiredResponse(responseId) ||
                        (currentId != null && responseId != currentId))) return
                interruptAudio()
                publish(LiveVoiceEvent.AssistantInterrupted)
            }
        }
    }

    private fun handleOpenAiResponse(frame: JsonObject) {
        val response = frame["response"] as? JsonObject ?: return
        val id = response.string("id")
        when (response.string("status")) {
            "completed" -> noticeResponseDone(id, completed = true)
            "cancelled", "failed", "incomplete" -> noticeResponseDone(id, completed = false)
        }
        when (response.string("status")) {
            "completed" -> {
                val calls = (response["output"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                    .filter { it.string("type") == "function_call" }
                if (calls.isNotEmpty()) receiveFunctionCalls(buildJsonObject { put("items", JsonArray(calls)) }, id)
            }
            "cancelled" -> if (!isRetiredResponse(id) && (lastResponseId == null || lastResponseId == id)) {
                interruptAudio()
                publish(LiveVoiceEvent.AssistantInterrupted)
            }
            "failed", "incomplete" -> {
                val details = response["status_details"] as? JsonObject
                abort(LiveVoiceException(OpenAiCallProtocol.errorKind(details?.get("error") as? JsonObject)))
            }
        }
    }

    private fun receiveFunctionCalls(frame: JsonObject, responseId: String?) {
        if (!config.enablePhoneDtmf && !config.agentTools) { invalidFrame(); return }
        val items = frame["items"] as? JsonArray
        if (items == null || items.size !in 1..LiveVoiceProtocol.MAX_FUNCTION_BATCH) {
            invalidFrame(); return
        }
        // Validate the complete envelope before publishing anything that can press a key.
        val parsed = items.map { element ->
            val item = element as? JsonObject ?: run { invalidFrame(); return }
            val id = item.string("call_id") ?: run { invalidFrame(); return }
            if (!LiveVoiceProtocol.validCallId(id)) { invalidFrame(); return }
            id to item
        }
        if (parsed.groupBy { it.first }.values.any { group -> group.map { it.second }.distinct().size > 1 }) {
            invalidFrame(); return
        }
        val newCalls = parsed.distinctBy { it.first }.filter { it.first !in toolCalls }
        if (toolCalls.size + newCalls.size > LiveVoiceProtocol.MAX_FUNCTION_CALLS) {
            invalidFrame(); return
        }
        if (newCalls.isEmpty()) return // At-most-once, including failed or still-running calls.
        val batch = ToolBatch(newCalls.map { it.first })
        newCalls.forEach { (id, _) -> toolCalls[id] = ToolCall(batch, responseId) }
        val stale = isRetiredResponse(responseId)
        if (!stale) acceptResponseIdentity(responseId)
        for ((id, item) in newCalls) {
            val name = item.string("name")
            val rawArguments = item.string("arguments")
            val arguments = if (rawArguments != null &&
                rawArguments.length <= LiveVoiceProtocol.maxArgumentCharsFor(name)) {
                try { Json.parseToJsonElement(rawArguments) as? JsonObject } catch (_: IllegalArgumentException) { null }
            } else null
            val error = when {
                stale -> "stale_response"
                name == LiveVoiceProtocol.DTMF_FUNCTION && config.enablePhoneDtmf ->
                    if (arguments == null || !LiveVoiceProtocol.validDtmfArguments(arguments)) "invalid_arguments" else null
                name in LiveVoiceProtocol.phoneDeskToolNames && config.enablePhoneDtmf ->
                    if (arguments == null || !LiveVoiceProtocol.validDeskArguments(name!!, arguments)) "invalid_arguments" else null
                name in LiveVoiceProtocol.deskToolNames && config.agentTools ->
                    if (arguments == null || !LiveVoiceProtocol.validDeskArguments(name!!, arguments)) "invalid_arguments" else null
                else -> "unsupported_tool"
            }
            if (error != null) {
                toolCalls.getValue(id).result = buildJsonObject { put("ok", false); put("error", error) }
            } else {
                publish(LiveVoiceEvent.FunctionCall(id, name!!, arguments!!))
                if (phase != Phase.ACTIVE) return
            }
        }
        flushToolBatch(batch)
    }

    @Synchronized private fun canDeliverFunctionCall(event: LiveVoiceEvent.FunctionCall): Boolean {
        if (phase != Phase.ACTIVE) return false
        val call = toolCalls[event.callId] ?: return false
        if (call.sent || call.result != null) return false
        if (!isRetiredResponse(call.responseId)) return true
        // A queued call may become stale while its consumer is handling earlier audio.
        call.result = buildJsonObject { put("ok", false); put("error", "stale_response") }
        flushToolBatch(call.batch)
        return false
    }

    private fun flushToolBatch(batch: ToolBatch): Boolean {
        val calls = batch.ids.map { toolCalls.getValue(it) }
        if (calls.any { it.sent }) return false
        if (calls.any { it.result == null }) return true
        val results = batch.ids.map { it to toolCalls.getValue(it).result!! }
        val sent = results.all { (id, result) -> send(OpenAiCallProtocol.toolResult(id, result)) } &&
            (isRetiredResponse(calls.first().responseId) || replies.ask("""{"type":"response.create"}"""))
        if (sent) calls.forEach { it.sent = true; it.result = null }
        return sent
    }

    private fun userItem(id: String): UserItemState {
        userItems[id]?.let { return it }
        if (userItems.size >= MAX_TRACKED_USER_ITEMS) {
            val oldest = userItems.keys.firstOrNull { it != currentUserItem } ?: userItems.keys.first()
            userItems.remove(oldest)?.let { evicted ->
                if (evicted.pending) unresolvedAnonymousTurn = true
            }
        }
        return UserItemState().also { userItems[id] = it }
    }

    /**
     * The current turn settled (final or failure): earlier turns still without a final have held back this
     * one turn already; from now on they are history (a late final arrives as not-current), so they stop
     * blocking later turns. Unsettled-prior is judged per turn, never latched for the whole session.
     */
    private fun settlePriorTurns() {
        unresolvedAnonymousTurn = false
        for (item in userItems.values) if (!item.ended) item.superseded = true
    }

    private fun finishCurrentUser() {
        currentUserItem = null
        userTurnActive = false
    }

    // Field priority when extracting ASR text: first non-empty field in ASR_TEXT_FIELDS wins.
    private fun asrText(frame: JsonObject): String? = ASR_TEXT_FIELDS.firstNotNullOfOrNull { key ->
        frame.string(key)?.takeIf { it.isNotEmpty() }
    }

    private fun isRetiredResponse(id: String?): Boolean = id != null && id in retiredResponseIds

    private fun acceptResponseIdentity(id: String?) {
        if (id == null) return
        if (lastResponseId != null && id != lastResponseId) retireResponse(lastResponseId)
        lastResponseId = id
    }

    private fun retireResponse(id: String?) {
        if (id == null) return
        noticeResponseDone(id, completed = false)
        retiredResponseIds.add(id)
        if (retiredResponseIds.size > MAX_RETIRED_RESPONSES) retiredResponseIds.remove(retiredResponseIds.first())
    }

    private fun interruptAudio() {
        cutNotices()
        // Text can arrive before synthesis starts. Retire that observed identity too.
        retireResponse(lastResponseId)
        lastResponseId = null
        if (!audioActive) return
        retireResponse(audioId)
        audioActive = false
        audioId = null
    }

    @Synchronized private fun closing(webSocket: WebSocket, code: Int) {
        if (phase == Phase.ENDED) return
        if (phase == Phase.CONNECTING || phase == Phase.CREATING || phase == Phase.CONFIGURING || (!discardPending && code != 1000)) {
            abort(LiveVoiceException(LiveVoiceException.Kind.NETWORK, code.toLong()))
            return
        }
        phase = Phase.ENDING_SOCKET
        armCloseWatchdog()
        webSocket.close(1000, null)
    }

    @Synchronized private fun socketClosed(code: Int) {
        val expected = phase == Phase.ENDING_SOCKET || (phase == Phase.ACTIVE && code == 1000)
        end(if (expected) null else LiveVoiceException(LiveVoiceException.Kind.NETWORK, code.toLong()))
    }

    private fun publish(event: LiveVoiceEvent) {
        if (phase == Phase.ACTIVE && output.trySend(event).isFailure) {
            // Do not replay stale audio if the consumer has fallen behind.
            end(LiveVoiceException(LiveVoiceException.Kind.BACKPRESSURE), cancelSocket = true, dropMedia = true)
        }
    }

    private fun send(frame: String): Boolean {
        val connection = socket
        if (connection != null && connection.queueSize() + frame.length <= MAX_SEND_QUEUE_BYTES && connection.send(frame)) return true
        val kind = if (connection != null && connection.queueSize() + frame.length > MAX_SEND_QUEUE_BYTES) {
            LiveVoiceException.Kind.BACKPRESSURE
        } else LiveVoiceException.Kind.NETWORK
        abort(LiveVoiceException(kind))
        return false
    }

    private fun nextId() = "ezer_${++sequence}"

    private fun armCloseWatchdog() {
        if (closeWatchdog != null) return
        closeWatchdog = cleanupScope.launch {
            delay(closeTimeoutMs)
            synchronized(this@LiveVoiceSession) { end(null, cancelSocket = true) }
        }
    }

    private fun end(error: LiveVoiceException?, cancelSocket: Boolean = false, dropMedia: Boolean = false) {
        if (phase == Phase.ENDED) return
        phase = Phase.ENDED
        closeWatchdog?.cancel()
        cutNotices()
        val connection = socket
        socket = null
        if (cancelSocket) connection?.cancel()
        if (dropMedia) discardPending = true
        terminal = error?.let(LiveVoiceEvent::Failed) ?: LiveVoiceEvent.Closed
        output.close()
        ready.completeExceptionally(error ?: LiveVoiceException(LiveVoiceException.Kind.NETWORK))
        closed.complete(Unit)
    }

    private companion object {
        val ASR_TEXT_FIELDS = listOf("text", "delta", "transcript", "content")
        const val MAX_SEND_QUEUE_BYTES = 32 * 1024 // Well below OkHttp's 16 MiB default WebSocket queue.
        const val MAX_TRANSCRIPT_CHARS = 16_384
        const val MAX_TRACKED_USER_ITEMS = 64
        const val MAX_RETIRED_RESPONSES = 64
        val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
