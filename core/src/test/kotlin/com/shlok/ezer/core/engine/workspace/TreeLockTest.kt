package com.shlok.ezer.core.engine.workspace

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random

class TreeLockTest {
    private val tree = TreeLock()

    private suspend fun stillWorks() = assertEquals(1, withTimeout(2_000) { tree.exclusive { 1 } })

    /** Starts [block] and returns when it is inside; the result ends it. */
    private suspend fun CoroutineScope.inside(enter: suspend (suspend () -> Unit) -> Unit): CompletableDeferred<Unit> {
        val entered = CompletableDeferred<Unit>()
        val leave = CompletableDeferred<Unit>()
        launch(Dispatchers.Default) { enter { entered.complete(Unit); leave.await() } }
        entered.await()
        return leave
    }

    @Test(timeout = 60_000) fun nobodyWorksBesideAnExclusive() = runBlocking {
        val sharing = AtomicInteger(); val alone = AtomicInteger(); val done = AtomicInteger(); val most = AtomicInteger()
        List(50) { i ->
            launch(Dispatchers.Default) {
                val random = Random(i)
                repeat(40) {
                    when (random.nextInt(4)) {
                        0 -> tree.exclusive {
                            assertEquals(1, alone.incrementAndGet()); assertEquals(0, sharing.get())
                            tree.shared { yield() }
                            assertEquals(0, sharing.get()); alone.decrementAndGet()
                        }
                        1 -> tree.lease { }.let { yield(); it.close() }
                        else -> tree.shared {
                            most.accumulateAndGet(sharing.incrementAndGet(), ::maxOf)
                            tree.shared { yield() }
                            assertEquals(0, alone.get()); sharing.decrementAndGet()
                        }
                    }
                }
                done.incrementAndGet()
            }
        }.forEach { it.join() }
        assertEquals(50, done.get())
        assertTrue("shared work never overlapped", most.get() > 1)
    }

    @Test(timeout = 20_000) fun aWaitingExclusiveStopsNewWorkButNotNestedWork() = runBlocking {
        val go = CompletableDeferred<Unit>(); val nested = CompletableDeferred<Unit>()
        val leave = inside { hold -> tree.shared { coroutineScope { launch { go.await(); tree.shared { nested.complete(Unit) } }; hold() } } }
        val order = mutableListOf<String>()
        val exclusive = launch(start = CoroutineStart.UNDISPATCHED) { tree.exclusive { order += "exclusive" } }
        val late = launch(start = CoroutineStart.UNDISPATCHED) { tree.shared { order += "shared" } }
        go.complete(Unit)
        nested.await()
        delay(50)
        assertTrue(order.isEmpty())
        leave.complete(Unit)
        exclusive.join(); late.join()
        assertEquals(listOf("exclusive", "shared"), order)
    }

    @Test(timeout = 20_000) fun holdsNestExceptExclusiveInShared() = runBlocking {
        assertEquals(3, tree.exclusive { tree.exclusive { tree.shared { tree.exclusive { 3 } } } })
        try {
            tree.shared { tree.exclusive { fail("ran beside other shared work") } }
            fail("accepted")
        } catch (e: IllegalStateException) {
            assertEquals("exclusive() must not be called while sharing the tree", e.message)
        }
        for (hold in listOf<suspend (suspend () -> Unit) -> Unit>({ tree.shared(it) }, { tree.exclusive(it) })) {
            try {
                hold { tree.lease { } }
                fail("accepted")
            } catch (e: IllegalStateException) {
                assertEquals("lease() must not be called while holding the tree", e.message)
            }
        }
        val other = TreeLock()
        assertEquals(4, tree.shared { other.exclusive { tree.shared { other.shared { 4 } } } })
        stillWorks()
    }

    @Test(timeout = 20_000) fun errorsAndCancelsFreeTheHold() = runBlocking {
        for (hold in listOf<suspend (suspend () -> Unit) -> Unit>({ tree.shared(it) }, { tree.exclusive(it) })) {
            try { hold { error("mine") }; fail() } catch (e: IllegalStateException) { assertEquals("mine", e.message) }
            val job = launch(start = CoroutineStart.UNDISPATCHED) { hold { delay(60_000) } }
            job.cancelAndJoin()
            stillWorks()
        }
        val leave = inside { tree.exclusive(it) }
        val waiting = listOf(
            launch(start = CoroutineStart.UNDISPATCHED) { tree.shared { } },
            launch(start = CoroutineStart.UNDISPATCHED) { tree.exclusive { } },
            launch(start = CoroutineStart.UNDISPATCHED) { tree.lease { fail("revoked") } },
        )
        waiting.forEach { it.cancelAndJoin() }
        leave.complete(Unit)
        stillWorks()
        val sharing = inside { tree.shared(it) }
        launch(start = CoroutineStart.UNDISPATCHED) { tree.exclusive { fail("ran") } }.cancelAndJoin()
        withTimeout(2_000) { tree.shared { } }
        sharing.complete(Unit)
        stillWorks()
    }

    @Test(timeout = 20_000) fun exclusiveTakesLeasesBackOnceAndIgnoresTheirErrors() = runBlocking {
        val calls = AtomicInteger()
        lateinit var self: TreeLock.Lease
        self = tree.lease { assertTrue(self.revoked); self.close(); calls.incrementAndGet() }
        val bad = tree.lease { calls.incrementAndGet(); throw NoClassDefFoundError("mine") }
        val closed = tree.lease { fail("closed before") }
        closed.close(); closed.close()
        repeat(2) { stillWorks() }
        assertEquals(2, calls.get())
        assertTrue(self.revoked && bad.revoked)
        bad.close()
        assertTrue(bad.revoked)
        assertFalse(closed.revoked)
    }

    @Test(timeout = 20_000) fun aLeaseAskedForMeanwhileIsFreshAndSharedWorkGoesOnBesideIt() = runBlocking {
        val leave = inside { tree.exclusive(it) }
        val pending = async(start = CoroutineStart.UNDISPATCHED) { tree.lease { fail("revoked") } }
        delay(50)
        assertFalse(pending.isCompleted)
        leave.complete(Unit)
        val lease = pending.await()
        assertFalse(lease.revoked)
        withTimeout(2_000) { tree.shared { } }
        lease.close()
    }

    @Test(timeout = 20_000) fun aCancelDuringASlowRevokeKeepsTheLockWhole() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val stopped = AtomicInteger()
        tree.lease { started.complete(Unit); Thread.sleep(300); stopped.incrementAndGet() }
        val second = tree.lease { stopped.incrementAndGet() }
        val job = launch(Dispatchers.Default) { tree.exclusive { fail("ran after the cancel") } }
        started.await()
        job.cancelAndJoin()
        assertEquals(2, stopped.get())
        assertTrue(second.revoked)
        stillWorks()
    }

    @Test(timeout = 20_000) fun aCancelledCoroutineGetsNoLease() = runBlocking {
        launch {
            currentCoroutineContext()[Job]!!.cancel()
            try { tree.lease { fail("revoked") }; fail("given") } catch (_: CancellationException) { }
        }.join()
        stillWorks()
    }

    @Test(timeout = 60_000) fun closeAndRevokeAtTheSameMoment() = runBlocking {
        repeat(500) {
            val calls = AtomicInteger()
            val lease = tree.lease { calls.incrementAndGet() }
            val both = CyclicBarrier(2)
            val closer = thread { both.await(); lease.close() }
            withContext(Dispatchers.IO) { both.await() }
            tree.exclusive { }
            closer.join()
            assertEquals(if (lease.revoked) 1 else 0, calls.get())
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    @Test(timeout = 20_000) fun aJobThatOutlivesItsBlockHasNoHoldAnyMore() = runBlocking {
        val go = CompletableDeferred<Unit>()
        val orphan = tree.shared { val held = currentCoroutineContext().minusKey(Job); GlobalScope.async(held) { go.await(); tree.exclusive { "alone" } } }
        val leave = inside { tree.shared(it) }
        go.complete(Unit)
        delay(50)
        assertFalse(orphan.isCompleted)
        leave.complete(Unit)
        assertEquals("alone", orphan.await())

        val inNested = CompletableDeferred<Unit>(); val end = CompletableDeferred<Unit>()
        val straggler = tree.shared {
            val held = currentCoroutineContext().minusKey(Job)
            GlobalScope.async(held) { tree.shared { inNested.complete(Unit); end.await() } }.also { inNested.await() }
        }
        val exclusive = async(start = CoroutineStart.UNDISPATCHED) { tree.exclusive { 1 } }
        delay(50)
        assertFalse(exclusive.isCompleted)
        end.complete(Unit)
        awaitAll(straggler, exclusive)
        stillWorks()
    }
}
