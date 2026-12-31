package com.shlok.ezer.core.engine.workspace

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Keeps replacing or deleting the sandbox apart from work in it. First come, first served: everybody passes one
 * entrance, and [exclusive] keeps it until it is done. A hold travels with the coroutine, so calls may be nested.
 */
class TreeLock(private val revokeOn: CoroutineDispatcher = Dispatchers.IO) {
    private val entrance = Mutex()
    private val sharing = MutableStateFlow(0)
    /** Closed from any thread at any time, so it is walked as it is and never copied by its size. */
    private val leases: MutableSet<Lease> = ConcurrentHashMap.newKeySet()
    private val holdKey = object : CoroutineContext.Key<Hold> {}

    /** Many at once, never next to someone else's [exclusive]. */
    suspend fun <T> shared(block: suspend () -> T): T {
        entered()?.let { return it.leaveAfter(block) }
        entrance.withLock { sharing.update { it + 1 } }
        return hold(Hold(holdKey, alone = false) { sharing.update { it - 1 } }, block)
    }

    /**
     * Alone: takes back all leases, then waits for the running [shared] work.
     * Not allowed inside [shared]: two of them would wait for each other for ever.
     */
    suspend fun <T> exclusive(block: suspend () -> T): T {
        entered()?.let { hold ->
            return hold.leaveAfter {
                check(hold.alone) { "exclusive() must not be called while sharing the tree" }
                block()
            }
        }
        entrance.lock()
        return hold(Hold(holdKey, alone = true) { entrance.unlock() }) {
            if (leases.isNotEmpty()) withContext(NonCancellable + revokeOn) { for (lease in leases) lease.revoke() }
            sharing.first { it == 0 }
            block()
        }
    }

    /** A long hold for a process, which [exclusive] may take back. The holder looks at [Lease.revoked] after starting it. */
    suspend fun lease(onRevoke: () -> Unit): Lease {
        check(currentCoroutineContext()[holdKey]?.inUse != true) { "lease() must not be called while holding the tree" }
        currentCoroutineContext().ensureActive()
        return entrance.withLock { Lease(leases, onRevoke).also { leases += it } }
    }

    /** The hold of this coroutine, entered once more. Null without one, also for a job that outlived the block it came from. */
    private suspend fun entered(): Hold? = currentCoroutineContext()[holdKey]?.takeIf { it.enter() }

    private suspend fun <T> hold(hold: Hold, block: suspend () -> T): T = hold.leaveAfter { withContext(hold) { block() } }

    /** Free only when the last nested call has left, even if that one runs in a job that lives longer. */
    private class Hold(key: CoroutineContext.Key<Hold>, val alone: Boolean, private val free: () -> Unit) : AbstractCoroutineContextElement(key) {
        private val users = AtomicInteger(1)
        val inUse: Boolean get() = users.get() > 0

        fun enter(): Boolean = users.getAndUpdate { if (it == 0) 0 else it + 1 } > 0

        suspend fun <T> leaveAfter(block: suspend () -> T): T = try {
            block()
        } finally {
            if (users.decrementAndGet() == 0) free()
        }
    }

    class Lease internal constructor(private val all: MutableSet<Lease>, private val onRevoke: () -> Unit) : Closeable {
        private enum class State { Active, Closed, Revoked }

        private val state = AtomicReference(State.Active)

        val revoked: Boolean get() = state.get() == State.Revoked

        internal fun revoke() {
            if (!state.compareAndSet(State.Active, State.Revoked)) return
            all -= this
            // A holder that cannot stop its process must not keep the sandbox from being repaired.
            runCatching { onRevoke() }
        }

        override fun close() {
            if (state.compareAndSet(State.Active, State.Closed)) all -= this
        }
    }
}
