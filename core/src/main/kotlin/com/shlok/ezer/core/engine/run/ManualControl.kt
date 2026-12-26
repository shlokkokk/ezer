package com.shlok.ezer.core.engine.run

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

class ManualControl(
    private val cancelManualTouch: suspend () -> Unit = {},
) {
    enum class State {
        Automatic,
        Requesting,
        Manual,
        Closed,
    }

    class Interrupted : Exception(CHANGED)

    class Session {
        internal val cancelled = MutableStateFlow(false)
        val isCancelled: Boolean get() = cancelled.value
        fun cancel() {
            cancelled.value = true
        }
    }

    class Observer {
        internal var version: Long = -1L
    }

    private class Lease(val owner: ManualControl) : AbstractCoroutineContextElement(Key) {
        @Volatile var active: Boolean = true
        companion object Key : CoroutineContext.Key<Lease>
    }

    private class Plan(
        val owner: ManualControl,
        val participant: Any?,
        val version: Long,
    ) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Plan>
    }

    private val ownership = Mutex()
    private val input = Mutex()
    private val _state = MutableStateFlow(State.Automatic)
    private val activeActions = MutableStateFlow(0)

    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile var currentSession: Session? = null
        private set

    @Volatile var version: Long = 0L
        private set

    suspend fun awaitAutomatic() {
        _state.first { it != State.Requesting && it != State.Manual }
        if (_state.value == State.Closed) throw Interrupted()
    }

    suspend fun <T> plan(participant: Any? = null, block: suspend () -> T): T {
        val currentVersion = version
        val planElement = Plan(this, participant, currentVersion)
        return withContext(planElement) {
            block()
        }
    }

    suspend fun <T> automatic(
        allowsChange: Boolean = true,
        waitIfManual: Boolean = false,
        retry: (T) -> Boolean = { false },
        observer: Observer? = null,
        block: suspend () -> T,
    ): T {
        val plan = coroutineContext[Plan]?.takeIf { it.owner === this }
        val existingLease = coroutineContext[Lease]?.takeIf { it.owner === this && it.active }
        if (existingLease != null) {
            return block()
        }

        while (true) {
            if (_state.value == State.Closed) throw Interrupted()
            if (waitIfManual) {
                awaitAutomatic()
            }
            if (plan != null && plan.version != version) {
                throw Interrupted()
            }

            val acquired = ownership.withLock {
                when (_state.value) {
                    State.Automatic -> {
                        if (plan != null && plan.version != version) {
                            throw Interrupted()
                        }
                        if (observer != null) {
                            observer.version = version
                        }
                        activeActions.value = activeActions.value + 1
                        true
                    }
                    State.Closed -> throw Interrupted()
                    State.Requesting, State.Manual -> false
                }
            }

            if (!acquired) {
                if (waitIfManual) {
                    awaitAutomatic()
                    continue
                }
                throw Interrupted()
            }

            val lease = Lease(this)
            val result = try {
                withContext(lease) {
                    block()
                }
            } finally {
                lease.active = false
                withContext(NonCancellable) {
                    ownership.withLock {
                        activeActions.value = (activeActions.value - 1).coerceAtLeast(0)
                    }
                }
            }

            if (allowsChange && retry(result) && _state.value == State.Automatic) {
                continue
            }
            return result
        }
    }

    suspend fun begin(timeoutMs: Long = DEFAULT_TIMEOUT_MS, session: Session = Session()): Boolean {
        val movedToRequesting = ownership.withLock {
            if (_state.value != State.Automatic) return false
            _state.value = State.Requesting
            true
        }
        if (!movedToRequesting) return false

        val drained = try {
            withTimeoutOrNull(timeoutMs.coerceAtLeast(0L)) {
                combine(activeActions, session.cancelled, _state) { active, cancelled, st ->
                    active == 0 || cancelled || st != State.Requesting
                }.first { it }
                !session.isCancelled && _state.value == State.Requesting && activeActions.value == 0
            } ?: false
        } catch (e: CancellationException) {
            rollbackRequesting()
            throw e
        }

        if (!drained) {
            rollbackRequesting()
            return false
        }

        return input.withLock {
            ownership.withLock {
                if (_state.value != State.Requesting || session.isCancelled || activeActions.value > 0) {
                    if (_state.value == State.Requesting) {
                        _state.value = State.Automatic
                    }
                    false
                } else {
                    currentSession = session
                    version++
                    _state.value = State.Manual
                    true
                }
            }
        }
    }

    private suspend fun rollbackRequesting() {
        withContext(NonCancellable) {
            ownership.withLock {
                if (_state.value == State.Requesting) {
                    _state.value = State.Automatic
                }
            }
        }
    }

    suspend fun <T> userInput(session: Session? = currentSession, block: suspend () -> T): T? = input.withLock {
        val active = ownership.withLock {
            _state.value == State.Manual && session != null && currentSession === session && !session.isCancelled
        }
        if (!active) return@withLock null
        block()
    }

    suspend fun reconfigure(block: suspend () -> Boolean): Boolean {
        while (true) {
            when (_state.value) {
                State.Closed -> return false
                State.Requesting -> {
                    _state.first { it != State.Requesting }
                }
                State.Manual -> {
                    cancelManualTouch()
                    return input.withLock {
                        val changed = block()
                        ownership.withLock {
                            if (changed && _state.value != State.Closed) {
                                version++
                            }
                        }
                        changed
                    }
                }
                State.Automatic -> {
                    val ready = ownership.withLock {
                        if (_state.value != State.Automatic) return@withLock false
                        if (activeActions.value == 0) {
                            _state.value = State.Requesting
                            true
                        } else {
                            false
                        }
                    }
                    if (!ready) {
                        activeActions.first { it == 0 }
                        continue
                    }
                    return try {
                        input.withLock {
                            val changed = block()
                            ownership.withLock {
                                if (changed && _state.value != State.Closed) {
                                    version++
                                }
                                if (_state.value == State.Requesting) {
                                    _state.value = State.Automatic
                                }
                            }
                            changed
                        }
                    } catch (t: Throwable) {
                        rollbackRequesting()
                        throw t
                    }
                }
            }
        }
    }

    suspend fun end(session: Session? = currentSession, accept: suspend () -> Boolean = { true }) {
        val shouldEnd = ownership.withLock {
            _state.value == State.Manual && (session == null || currentSession === session)
        }
        if (!shouldEnd) return
        if (!accept()) return
        cancelManualTouch()
        input.withLock {
            ownership.withLock {
                if (_state.value == State.Manual && (session == null || currentSession === session)) {
                    currentSession = null
                    version++
                    _state.value = State.Automatic
                }
            }
        }
    }

    suspend fun close() {
        ownership.withLock {
            currentSession?.cancel()
            currentSession = null
            _state.value = State.Closed
        }
    }

    companion object {
        const val CHANGED: String = "manual_control_changed"
        const val DEFAULT_TIMEOUT_MS: Long = 10_000L
    }
}
