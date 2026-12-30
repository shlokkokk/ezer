package com.shlok.ezer.core.engine.run

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Who may touch the screen of a task: the task or the user, never both. Each change of hands, and each change of the screen's size, gives a new
 * [version]. A step that was planned on an older one is not done, since the screen may show something else by now.
 */
class ManualControl(private val cancelManualTouch: suspend () -> Unit = {}) {
    enum class State { Automatic, Requesting, Manual, Closed }

    class Interrupted : Exception("The user changed the screen. Read the current screen again before acting.")

    /** One time that the user holds the screen. */
    class Session {
        internal val cancelled = MutableStateFlow(false)
        val isCancelled: Boolean get() = cancelled.value
        fun cancel() { cancelled.value = true }
    }

    /** Remembers up to which version somebody has seen the screen. */
    class Observer { @Volatile internal var version = 0L }

    private val now = MutableStateFlow(State.Automatic)
    val state = now.asStateFlow()

    @Volatile var currentSession: Session? = null
        private set
    @Volatile var version = 0L
        private set

    private val wholeTask = Observer()

    /** Held while it is decided whether a step may begin. */
    private val door = Mutex()
    private val steps = MutableStateFlow(0)

    /** Held while the user touches the screen, or while it changes hands. */
    private val hands = Mutex()

    /** Marks everything inside a step that may already touch the screen. */
    private class InStep(val of: ManualControl) : AbstractCoroutineContextElement(InStep) {
        @Volatile var lasts = true
        companion object Key : CoroutineContext.Key<InStep>
    }

    /** Marks a chain of steps thought out on one version. */
    private class Planned(val of: ManualControl, val by: Any, val on: Long) : AbstractCoroutineContextElement(Planned) {
        companion object Key : CoroutineContext.Key<Planned>
    }

    private suspend fun insideStep() = currentCoroutineContext()[InStep]?.let { it.of === this && it.lasts } == true

    suspend fun awaitAutomatic() {
        if (insideStep()) return
        if (now.first { it == State.Automatic || it == State.Closed } == State.Closed) throw CancellationException("run closed")
    }

    /** Steps in [block] are only done while the screen stays as it is now. */
    suspend fun <T> plan(participant: Any = this, block: suspend () -> T): T {
        awaitAutomatic()
        val outer = currentCoroutineContext()[Planned]
        if (outer != null && outer.of === this && outer.by === participant) return block()
        return withContext(Planned(this, participant, version)) { block() }
    }

    /**
     * One step of the task. [observation]: it only looks, so it is fine on a screen that nobody has seen yet. [refresh]: after it the screen counts
     * as seen by [observer], if [refreshed] says so.
     */
    suspend fun <T> automatic(
        observation: Boolean = false, refresh: Boolean = observation, refreshed: (T) -> Boolean = { true }, observer: Observer = wholeTask, block: suspend () -> T,
    ): T {
        if (insideStep()) return block()
        val plannedOn = currentCoroutineContext()[Planned]?.takeIf { it.of === this }?.on ?: version
        do awaitAutomatic() while (!enter())
        val step = InStep(this)
        try {
            if (plannedOn != version || !observation && observer.version != version) throw Interrupted()
            val result = withContext(step) { block() }
            if (refresh && refreshed(result)) observer.version = version
            return result
        } finally {
            step.lasts = false
            steps.update { it - 1 }
        }
    }

    private suspend fun enter(): Boolean = door.withLock { (now.value == State.Automatic).also { if (it) steps.update { n -> n + 1 } } }

    /** The user asks for the screen and gets it once the step that is running has ended. False when that takes too long or [session] is given up. */
    suspend fun begin(timeoutMs: Long = 10_000, session: Session = Session()): Boolean {
        var asked = false
        var given = false
        try {
            val free = withTimeoutOrNull(timeoutMs) {
                door.withLock { asked = !session.isCancelled && now.compareAndSet(State.Automatic, State.Requesting) }
                if (asked && steps.value > 0) combine(steps, session.cancelled) { running, gaveUp -> running == 0 || gaveUp }.first { it }
                asked && !session.isCancelled
            } ?: false
            if (!free) return false
            hands.withLock {
                if (!session.isCancelled && now.value == State.Requesting) {
                    currentSession = session
                    version++
                    now.value = State.Manual
                    given = true
                }
            }
            return given
        } finally {
            if (asked && !given) now.compareAndSet(State.Requesting, State.Automatic)
        }
    }

    /** One touch of the user. Null when the screen is not theirs, or no longer that of [session]. */
    suspend fun <T : Any> userInput(session: Session? = null, block: suspend () -> T): T? = hands.withLock {
        val theirs = now.value == State.Manual && (session == null || session === currentSession && !session.isCancelled)
        if (theirs) block() else null
    }

    /** Changes the size of the screen while nobody touches it. [block] says whether it did change. */
    suspend fun reconfigure(block: suspend () -> Boolean): Boolean {
        while (true) {
            val done = when (now.value) {
                State.Closed -> return false
                State.Requesting -> null.also { now.first { it != State.Requesting } }
                State.Manual -> changeWhile(State.Manual) { cancelManualTouch(); block() }
                State.Automatic -> door.withLock {
                    if (now.value != State.Automatic) null else {
                        steps.first { it == 0 }
                        changeWhile(State.Automatic, block)
                    }
                }
            }
            if (done != null) return done
        }
    }

    /** Null when the screen changed hands before. */
    private suspend fun changeWhile(state: State, change: suspend () -> Boolean): Boolean? = hands.withLock {
        if (now.value == state) change().also { if (it) version++ } else null
    }

    /** The user gives the screen back. [accepted] is asked once nobody touches it any more. */
    suspend fun end(session: Session? = null, accepted: suspend () -> Boolean = { true }) = hands.withLock {
        if (session != null && session !== currentSession || !accepted() || now.value != State.Manual) return@withLock
        cancelManualTouch()
        currentSession = null
        version++
        now.value = State.Automatic
    }

    suspend fun close() = hands.withLock {
        if (now.value == State.Manual) cancelManualTouch()
        currentSession = null
        now.value = State.Closed
    }

    companion object { const val CHANGED = "manual_control_changed" }
}
