package com.shlok.ezer.voice

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.receiveAsFlow

sealed interface SpeechEvent {
    
    data class Level(val value: Float) : SpeechEvent

    
    data class Partial(val stable: String, val tail: String) : SpeechEvent

    
    data object Converting : SpeechEvent

    
    data class Final(val text: String) : SpeechEvent

    data class Failed(val why: SpeechFailure) : SpeechEvent
}

sealed interface SpeechFailure {
    data object NoPermission : SpeechFailure
    data object Busy : SpeechFailure
    data object Network : SpeechFailure
    
    data object MicUnavailable : SpeechFailure
    
    data object AudioError : SpeechFailure
    
    data class ServiceNoPermission(val service: SpeechServiceTarget) : SpeechFailure
    data class Provider(val error: Exception) : SpeechFailure
    data class Unavailable(val why: SpeechEngineSpec.Why) : SpeechFailure
}

interface SpeechSession {
    
    val events: Flow<SpeechEvent>

    
    val live: Boolean

    
    val unlimited: Boolean get() = false

    
    fun release()

    
    fun cancel()
}

internal class SessionEvents {
    private val channel = Channel<SpeechEvent>(Channel.UNLIMITED)

    @Volatile
    var cancelled = false
        private set

    @Volatile
    var finished = false
        private set

    val flow: Flow<SpeechEvent> = channel.receiveAsFlow().filter { !cancelled }

    // Shares the lock of finish, so nothing slips in behind the result.
    @Synchronized
    fun send(e: SpeechEvent) {
        if (!finished && !cancelled) channel.trySend(e)
    }

    
    @Synchronized
    fun finish(e: SpeechEvent): Boolean {
        if (finished || cancelled) return false
        finished = true
        channel.trySend(e)
        channel.close()
        return true
    }

    
    @Synchronized
    fun cancel(): Boolean {
        if (cancelled) return false
        cancelled = true
        channel.close()
        return true
    }
}

internal class FailedSession(why: SpeechFailure) : SpeechSession {
    private val out = SessionEvents().also { it.finish(SpeechEvent.Failed(why)) }
    override val events: Flow<SpeechEvent> = out.flow
    override val live = false
    override fun release() {}
    override fun cancel() { out.cancel() }
}
