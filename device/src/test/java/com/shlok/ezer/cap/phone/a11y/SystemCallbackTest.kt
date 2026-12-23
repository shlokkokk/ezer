package com.shlok.ezer.cap.phone.a11y

import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SystemCallbackTest {
    @Test fun callbackAtOnceIsDelivered() = runTest {
        assertEquals(true, awaitSystemCallback<Boolean>(1_000L) { done -> done(true) })
    }

    @Test fun callbackBeforeTheDeadlineIsDelivered() = runTest {
        var complete: ((String) -> Boolean)? = null
        val wait = async { awaitSystemCallback<String>(1_000L) { done -> complete = done } }
        runCurrent()
        complete?.invoke("ok")
        assertEquals("ok", wait.await())
    }

    @Test fun waitsUntilTheDeadlineThenGivesUp() = runTest {
        var late: ((Boolean) -> Unit)? = null
        var accepted: Boolean? = null
        val wait = async { awaitSystemCallback<Boolean>(1_000L) { done -> late = { accepted = done(it) } } }
        advanceTimeBy(999)
        runCurrent()
        assertFalse("one millisecond short should not give up", wait.isCompleted)
        advanceTimeBy(1)
        runCurrent()
        assertNull(wait.await())
        late?.invoke(true)
        assertEquals(false, accepted)
    }

    @Test fun aLateCallbackAfterAGivenUpScreenshotIsReportedAsNotAccepted() = runTest {
        var complete: ((Int) -> Boolean)? = null
        val wait = async { awaitSystemCallback<Int>(10L) { done -> complete = done } }
        runCurrent()
        advanceTimeBy(10)
        runCurrent()
        assertNull(wait.await())
        assertEquals(false, complete?.invoke(7))
    }

    @Test fun cancellationEndsTheWaitWithoutReachingTheDeadline() = runTest {
        val wait = launch { awaitSystemCallback<Boolean>(60_000L) { } }
        runCurrent()
        wait.cancelAndJoin()
        assertTrue(wait.isCancelled)
        assertEquals("cancel should not wait for the deadline", 0L, testScheduler.currentTime)
    }

    @Test fun failureToStartPropagates() = runTest {
        var thrown: Throwable? = null
        try {
            awaitSystemCallback<Boolean>(1_000L) { error("no service") }
        } catch (e: IllegalStateException) {
            thrown = e
        }
        assertEquals("no service", thrown?.message)
    }

    @Test fun gestureWaitCoversTheLatestStrokePlusGrace() {
        assertEquals(80L + SYSTEM_CALLBACK_GRACE_MS, gestureResultWaitMs(listOf(0L to 80L)))
        assertEquals(210L + SYSTEM_CALLBACK_GRACE_MS, gestureResultWaitMs(listOf(0L to 60L, 150L to 60L)))
        assertEquals(500L + SYSTEM_CALLBACK_GRACE_MS, gestureResultWaitMs(listOf(0L to 300L, 0L to 500L)))
    }
}
