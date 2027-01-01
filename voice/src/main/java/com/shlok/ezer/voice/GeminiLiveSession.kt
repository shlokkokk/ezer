package com.shlok.ezer.voice

import com.shlok.ezer.voice.LiveVoiceProtocol.string
import java.util.concurrent.atomic.AtomicBoolean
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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/** How long the session waits for things the service may never send. */
internal class GeminiLiveTiming(
    val closeMs: Long = 3_000,
    val rejoinMs: Long = 10_000,
    /** A second drop this soon after going on means that going on does not help. */
    val rejoinAgainMs: Long = 10_000,
    val answerMs: Long = 8_000,
    val noticeMs: Long = 15_000,
    val tickMs: Long = 250,
)

/**
 * One conversation with Google's Live API. The service ends a connection after some minutes and says so before; the session
 * then goes on with a new one, and nobody in the call notices.
 */
class GeminiLiveSession internal constructor(
    private val config: LiveVoiceConfig,
    private val timing: GeminiLiveTiming,
    private val dial: (WebSocketListener) -> WebSocket,
) : CallRealtimeSession {
    private enum class Phase { Connecting, Active, Rejoining, Closing, Ended }

    private var phase = Phase.Connecting
    private var socket: WebSocket? = null
    /** Counts connections, so that a late word from an old one is known as such. */
    private var line = 0
    private var handle: String? = null
    private var leaveAtNanos: Long? = null
    private var joinedAtNanos = System.nanoTime()
    private var muted = false

    private val user = UserTurn()
    /** The service reports when speech starts and ends. Older models only send the words. */
    private var reportsSpeech = false
    /** The model is sending an answer. */
    private var answering = false
    /** The answer counts as running until the service has closed it, which can be later than its last sound. */
    private var turnOpen = false
    /** The user spoke over the answer. What still arrives of it is not for anyone's ears. */
    private var overtaken = false
    private var audioOpen = false
    private var textOpen = false
    /** An answer is due until then. */
    private var answerDueNanos: Long? = null

    private val outbox = ArrayDeque<Outgoing>()
    private var spoken: Notice? = null
    /** The model was given words to say. Nobody asked it for anything. */
    private var reciting = false
    private var ticker: Job? = null
    private val calls = GeminiLiveCalls(config)

    private val ready = CompletableDeferred<Unit>()
    private val closed = CompletableDeferred<Unit>()
    private val output = Channel<LiveVoiceEvent>(EVENT_BUFFER)
    private val collecting = AtomicBoolean(false)
    @Volatile private var discard = false
    private var terminal: LiveVoiceEvent = LiveVoiceEvent.Closed

    internal var droppedAtSetup = false
        private set

    override val playbackBufferBytes = LiveVoiceProtocol.OPENAI_MAX_PENDING_BYTES

    /** One reader. It has to keep up; when it does not, the session ends. */
    override val events: Flow<LiveVoiceEvent> = flow {
        check(collecting.compareAndSet(false, true)) { "Realtime events have one consumer" }
        for (event in output) if (!discard) emit(event)
        emit(terminal)
    }

    private class UserTurn {
        var open = false
        val words = StringBuilder()
    }

    private sealed interface Outgoing {
        class Note(val text: String) : Outgoing
        class Say(val frame: String, val notice: Notice?, val verbatim: Boolean) : Outgoing
    }

    private class Notice(val ended: (Boolean) -> Unit) {
        var heard = false
        var progressNanos = System.nanoTime()
    }

    // ---- connection ----

    @Synchronized internal fun open() = dialLine()

    internal suspend fun awaitReady() = ready.await()

    override suspend fun awaitClosed() = closed.await()

    private fun dialLine() {
        val id = ++line
        socket = dial(Listener(id))
    }

    private inner class Listener(private val id: Int) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) = onLine(id) {
            socket = webSocket
            send(GeminiLiveProtocol.setup(config, handle))
        }
        override fun onMessage(webSocket: WebSocket, text: String) = onLine(id) { received(text) }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = onLine(id) { received(bytes.utf8()) }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(NORMAL, null)
            onLine(id) { lost(GeminiLiveProtocol.closeKind(code, reason), code.toLong()) }
        }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) =
            onLine(id) { lost(GeminiLiveProtocol.closeKind(code, reason), code.toLong()) }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val code = response?.code
            response?.close()
            onLine(id) {
                if (code == null && phase == Phase.Connecting) droppedAtSetup = true
                lost(when (code) {
                    401, 403 -> LiveVoiceException.Kind.AUTH
                    429 -> LiveVoiceException.Kind.RATE_LIMITED
                    null -> LiveVoiceException.Kind.NETWORK
                    else -> LiveVoiceException.Kind.PROVIDER
                }, code?.toLong())
            }
        }
    }

    private fun onLine(id: Int, work: () -> Unit) = synchronized(this) { if (id == line && phase != Phase.Ended) work() }

    private fun lost(kind: LiveVoiceException.Kind, code: Long?) {
        if (phase == Phase.Closing) return end(null)
        val settled = System.nanoTime() - joinedAtNanos > timing.rejoinAgainMs * NANOS
        if (phase == Phase.Active && kind == LiveVoiceException.Kind.NETWORK && handle != null && settled) rejoin()
        else end(LiveVoiceException(kind, code))
    }

    /** Goes on with a new connection. What was under way on the old one is over. */
    private fun rejoin() {
        phase = Phase.Rejoining
        leaveAtNanos = null
        val old = socket
        line++
        old?.close(NORMAL, null)
        settleUser(last = true)
        closeAnswer(completed = false)
        overtaken = false
        answerDueNanos = null
        calls.orphan()
        dialLine()
        val mine = line
        scope.launch {
            delay(timing.rejoinMs)
            synchronized(this@GeminiLiveSession) {
                if (phase == Phase.Rejoining && line == mine) end(LiveVoiceException(LiveVoiceException.Kind.NETWORK), cancel = true)
            }
        }
    }

    private fun rejoinIfAsked(force: Boolean = false) {
        if (phase != Phase.Active || leaveAtNanos == null || handle == null) return
        if (force || !turnOpen && !user.open && answerDueNanos == null && !calls.waiting) rejoin()
    }

    // ---- from the service ----

    private fun received(text: String) {
        val frame = GeminiLiveProtocol.parse(text) ?: return end(LiveVoiceException(LiveVoiceException.Kind.PROTOCOL), cancel = true)
        if (frame["setupComplete"] != null && (phase == Phase.Connecting || phase == Phase.Rejoining)) {
            phase = Phase.Active
            joinedAtNanos = System.nanoTime()
            ready.complete(Unit)
        }
        if (phase != Phase.Active) return
        (frame["sessionResumptionUpdate"] as? JsonObject)?.string("newHandle")?.takeIf { it.isNotEmpty() }?.let { handle = it }
        when ((frame["voiceActivity"] as? JsonObject)?.string("type")) {
            "ACTIVITY_START" -> { reportsSpeech = true; userStarted() }
            "ACTIVITY_END" -> {
                reportsSpeech = true
                // The service closes the old answer before it reports this.
                overtaken = false
                publish(LiveVoiceEvent.InputAudioCommitted)
                settleUser(last = false)
            }
        }
        (frame["serverContent"] as? JsonObject)?.let(::content)
        ((frame["toolCall"] as? JsonObject)?.get("functionCalls") as? JsonArray)?.let(::functionCalls)
        ((frame["toolCallCancellation"] as? JsonObject)?.get("ids") as? JsonArray)
            ?.forEach { id -> (id as? JsonPrimitive)?.content?.let(calls::withdraw) }
        (frame["goAway"] as? JsonObject)?.let { leave ->
            val left = (GeminiLiveProtocol.millis(leave.string("timeLeft")) ?: 0) - LEAVE_EARLY_MS
            leaveAtNanos = System.nanoTime() + left.coerceAtLeast(0) * NANOS
            tick()
        }
        if (phase == Phase.Active) { rejoinIfAsked(); flush() }
    }

    private fun content(content: JsonObject) {
        fun flag(name: String) = (content[name] as? JsonPrimitive)?.booleanOrNull == true
        (content["inputTranscription"] as? JsonObject)?.string("text")?.let(::userWords)
        if (flag("interrupted")) {
            overtaken = overtaken || turnOpen
            closeAnswer(completed = false)
            publish(LiveVoiceEvent.AssistantInterrupted)
        }
        if (!overtaken) {
            (content["outputTranscription"] as? JsonObject)?.string("text")?.takeIf { it.isNotEmpty() }?.let {
                answerStarted()
                textOpen = true
                publish(LiveVoiceEvent.AssistantTranscript(it))
            }
            (content["modelTurn"] as? JsonObject)?.let { turn ->
                val sound = GeminiLiveProtocol.sound(turn) ?: return end(LiveVoiceException(LiveVoiceException.Kind.PROTOCOL), cancel = true)
                answerStarted()
                sound.forEach(::play)
            }
        }
        if (flag("generationComplete")) closeAnswer(completed = true)
        if (flag("turnComplete")) {
            closeAnswer(completed = true)
            turnOpen = false
            // The end of an answer the user spoke over says nothing about what the user is saying now.
            if (overtaken) overtaken = false else {
                answerDueNanos = null
                if (spoken == null && !calls.waiting) reciting = false
                settleUser(last = true)
            }
        }
    }

    private fun play(pcm: ByteArray) {
        if (pcm.isEmpty()) return
        if (!audioOpen) { audioOpen = true; publish(LiveVoiceEvent.AssistantAudioStarted) }
        spoken?.let { it.heard = true; it.progressNanos = System.nanoTime() }
        for (from in pcm.indices step LiveVoiceProtocol.MAX_OUTPUT_BYTES) {
            publish(LiveVoiceEvent.Audio(pcm.copyOfRange(from, minOf(pcm.size, from + LiveVoiceProtocol.MAX_OUTPUT_BYTES))))
        }
    }

    private fun answerStarted() {
        answering = true
        turnOpen = true
        answerDueNanos = null
        settleUser(last = false)
    }

    private fun closeAnswer(completed: Boolean) {
        answering = false
        if (textOpen) { textOpen = false; if (completed) publish(LiveVoiceEvent.AssistantTextEnded) }
        if (audioOpen) { audioOpen = false; if (completed) publish(LiveVoiceEvent.AssistantAudioEnded) }
        // A notice is over with its answer, not with the end of something said before it.
        spoken?.let { if (!completed || it.heard) finish(it, completed && it.heard) }
        if (!completed) turnOpen = false
    }

    // ---- the user's turn ----

    private fun userStarted() {
        settleUser(last = true)
        user.open = true
        reciting = false
        user.words.clear()
        overtaken = overtaken || turnOpen
        closeAnswer(completed = false)
        answerDueNanos = null
        dropNotices()
        publish(LiveVoiceEvent.UserSpeaking)
    }

    private fun userWords(text: String) {
        if (text.isEmpty()) return
        if (!user.open) {
            // Words can arrive after the answer to them has begun. They are history then, not a new turn.
            if (reportsSpeech || answering) return final(text)
            userStarted()
        }
        if (user.words.length < MAX_TRANSCRIPT_CHARS + 1) user.words.append(text)
        if (answering) settleUser(last = false)
    }

    /** The user has finished. Without words yet they are waited for, unless this was the [last] chance. */
    private fun settleUser(last: Boolean) {
        if (!user.open) return
        val words = user.words.toString().trim()
        if (words.isEmpty() && !last) return
        user.open = false
        user.words.clear()
        if (words.isNotEmpty()) {
            final(words)
            if (!answering) answerDueNanos = System.nanoTime() + timing.answerMs * NANOS
        }
        publish(LiveVoiceEvent.UserSpeechEnded)
        if (words.isEmpty()) publish(LiveVoiceEvent.UserTranscriptionEmpty)
    }

    private fun final(text: String) {
        val words = text.trim()
        if (words.isEmpty()) return
        publish(LiveVoiceEvent.UserTranscript(
            words.take(MAX_TRANSCRIPT_CHARS), isFinal = true, isCompleteFinal = words.length <= MAX_TRANSCRIPT_CHARS,
        ))
    }

    // ---- tools ----

    private fun functionCalls(frames: JsonArray) {
        if (overtaken) return
        // The model has stopped for its tools. What it said before is complete.
        settleUser(last = false)
        answerDueNanos = null
        val fresh = calls.take(frames) ?: return end(LiveVoiceException(LiveVoiceException.Kind.PROTOCOL), cancel = true)
        if (reciting) fresh.forEach { calls.answer(it.callId, NOT_ASKED) } else fresh.forEach(::publish)
        calls.ready().forEach(::answer)
    }

    /** Once per call. The results of calls that came together go back together. */
    @Synchronized override fun sendToolResult(callId: String, result: JsonObject): Boolean {
        if (!talking || result.toString().length > LiveVoiceProtocol.MAX_TOOL_RESULT_CHARS) return false
        if (!calls.answer(callId, result)) return false
        calls.ready().forEach(::answer)
        rejoinIfAsked()
        return phase != Phase.Ended
    }

    private fun answer(batch: GeminiLiveCalls.Batch) {
        if (batch.answers.isNotEmpty() && send(GeminiLiveProtocol.toolResults(batch.answers))) {
            answerDueNanos = System.nanoTime() + timing.answerMs * NANOS
        }
        // The service no longer waits for these. What came of them is still worth knowing.
        batch.late.forEach { outbox.addLast(Outgoing.Note("[Result of ${it.name}] ${it.result}")) }
        flush()
    }

    // ---- from the call ----

    private val talking get() = phase == Phase.Active || phase == Phase.Rejoining

    @Synchronized override fun sendPcm16(bytes: ByteArray, byteCount: Int): Boolean {
        if (!talking || muted || byteCount !in 2..LiveVoiceProtocol.MAX_INPUT_BYTES || byteCount > bytes.size || byteCount % 2 != 0) return false
        // Between two connections a moment of sound is lost, which is better than the call.
        if (phase == Phase.Rejoining) return true
        send(GeminiLiveProtocol.audio(bytes, byteCount))
        return talking
    }

    @Synchronized override fun setMuted(muted: Boolean): Boolean {
        if (!talking) return false
        if (muted && !this.muted && phase == Phase.Active) send(GeminiLiveProtocol.AUDIO_PAUSED)
        this.muted = muted
        return talking
    }

    @Synchronized override fun sendGreeting(text: String): Boolean {
        if (text.isBlank() || text.length > MAX_GREETING_CHARS) return false
        return put(Outgoing.Say(GeminiLiveProtocol.greeting(text), null, verbatim = true))
    }

    @Synchronized override fun sendNotice(text: String, ended: (spoken: Boolean) -> Unit): Boolean =
        fits(text) && put(Outgoing.Say(GeminiLiveProtocol.greeting(text), Notice(ended), verbatim = true))

    @Synchronized override fun sendCue(text: String, ended: (spoken: Boolean) -> Unit): Boolean =
        fits(text) && put(Outgoing.Say(GeminiLiveProtocol.say(text), Notice(ended), verbatim = false))

    @Synchronized override fun sendContext(text: String): Boolean = fits(text) && put(Outgoing.Note(text))

    private fun fits(text: String) = text.isNotBlank() && text.length <= LiveVoiceProtocol.MAX_TOOL_RESULT_CHARS

    private fun put(item: Outgoing): Boolean {
        if (!talking) return false
        outbox.addLast(item)
        flush()
        return talking
    }

    /** Text cuts off whoever is talking, so it waits for a quiet moment. */
    private fun flush() {
        while (outbox.isNotEmpty() && phase == Phase.Active && !turnOpen && !user.open && answerDueNanos == null && !calls.waiting) {
            when (val item = outbox.removeFirst()) {
                is Outgoing.Note -> send(GeminiLiveProtocol.note(item.text))
                is Outgoing.Say -> {
                    spoken = item.notice?.also { it.progressNanos = System.nanoTime() }
                    answerDueNanos = System.nanoTime() + timing.answerMs * NANOS
                    reciting = item.verbatim
                    send(item.frame)
                }
            }
        }
        tick()
    }

    private fun tick() {
        if (ticker != null || phase == Phase.Ended || outbox.isEmpty() && spoken == null && leaveAtNanos == null && answerDueNanos == null) return
        ticker = scope.launch {
            delay(timing.tickMs)
            synchronized(this@GeminiLiveSession) {
                ticker = null
                val now = System.nanoTime()
                if (answerDueNanos?.let { now - it > 0 } == true) answerDueNanos = null
                spoken?.let { if (now - it.progressNanos > timing.noticeMs * NANOS) finish(it, false) }
                outbox.filterIsInstance<Outgoing.Say>().filter { say -> say.notice?.let { now - it.progressNanos > QUEUE_MS * NANOS } == true }
                    .forEach { outbox.remove(it); it.notice?.ended?.invoke(false) }
                if (leaveAtNanos?.let { now - it >= 0 } == true) {
                    // Without a way to go on the service will end the call itself.
                    if (handle == null) leaveAtNanos = null else rejoinIfAsked(force = true)
                }
                flush()
            }
        }
    }

    private fun finish(notice: Notice, heard: Boolean) {
        if (spoken === notice) spoken = null
        notice.ended(heard)
    }

    private fun dropNotices() {
        spoken?.let { finish(it, false) }
        val waiting = outbox.filterIsInstance<Outgoing.Say>().filter { it.notice != null }
        outbox.removeAll(waiting.toSet())
        waiting.forEach { it.notice?.ended?.invoke(false) }
    }

    // ---- the end ----

    @Synchronized override fun close() {
        if (phase == Phase.Ended || phase == Phase.Closing) return
        discard = true
        phase = Phase.Closing
        if (socket?.close(NORMAL, null) != true) return end(null, cancel = true)
        scope.launch {
            delay(timing.closeMs)
            synchronized(this@GeminiLiveSession) { end(null, cancel = true) }
        }
    }

    @Synchronized internal fun abort(error: LiveVoiceException) = end(if (discard) null else error, cancel = true)

    private fun end(error: LiveVoiceException?, cancel: Boolean = false) {
        if (phase == Phase.Ended) return
        phase = Phase.Ended
        val old = socket
        socket = null
        if (cancel) old?.cancel()
        dropNotices()
        outbox.clear()
        ticker?.cancel()
        terminal = error?.let(LiveVoiceEvent::Failed) ?: LiveVoiceEvent.Closed
        output.close()
        ready.completeExceptionally(error ?: LiveVoiceException(LiveVoiceException.Kind.NETWORK))
        closed.complete(Unit)
    }

    private fun publish(event: LiveVoiceEvent) {
        if (phase == Phase.Ended || phase == Phase.Closing || !output.trySend(event).isFailure) return
        discard = true
        end(LiveVoiceException(LiveVoiceException.Kind.BACKPRESSURE), cancel = true)
    }

    private fun send(frame: String): Boolean {
        val connection = socket ?: return false
        val full = connection.queueSize() + frame.length > MAX_QUEUE_BYTES
        if (!full && connection.send(frame)) return true
        if (full) end(LiveVoiceException(LiveVoiceException.Kind.BACKPRESSURE), cancel = true) else lost(LiveVoiceException.Kind.NETWORK, null)
        return false
    }

    private companion object {
        const val NORMAL = 1000
        val NOT_ASKED = buildJsonObject { put("ok", false); put("error", "not_a_request"); put("message", "Nobody asked for this. Say the given words.") }
        const val NANOS = 1_000_000L
        const val EVENT_BUFFER = 128
        const val MAX_TRANSCRIPT_CHARS = 16_384
        const val MAX_GREETING_CHARS = 1_024
        /** The settings with the longest instructions fit in. */
        const val MAX_QUEUE_BYTES = 256 * 1024
        const val LEAVE_EARLY_MS = 1_500L
        const val QUEUE_MS = 60_000L
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
