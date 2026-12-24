package com.shlok.ezer.task

import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class RunJobTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val steps = CopyOnWriteArrayList<String>()

    @After fun tearDown() = scope.cancel()

    /** As the service does it: a run that is cancelled has the result "stopped". */
    private suspend fun result(work: suspend () -> String): String = try {
        work()
    } catch (_: CancellationException) {
        "stopped"
    }

    private suspend fun step(name: String) {
        withContext(Dispatchers.IO) { yield() }
        steps += name
    }

    @Test fun aRunStoppedBeforeItsFirstLineStillEnds() = runBlocking {
        repeat(200) {
            steps.clear()
            val job = scope.launchRun(EmptyCoroutineContext, { result { yield(); "done" } }) { step("end $it") }
            job.cancel()
            withTimeout(5_000) { job.join() }
            assertEquals(1, steps.size)
        }
    }

    @Test fun stopDuringTheCleanupKeepsTheResultAndCleansUpFully() = runBlocking {
        val cleaning = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val job = scope.launchRun(EmptyCoroutineContext, {
            result {
                withFullCleanup({ step("sound back"); cleaning.complete(Unit); stopped.await(); step("display closed"); step("phone locked") }) { "answer" }
            }
        }) { step("sent $it"); step("place free") }
        cleaning.await()
        job.cancel()
        stopped.complete(Unit)
        withTimeout(5_000) { job.join() }
        assertEquals(listOf("sound back", "display closed", "phone locked", "sent answer", "place free"), steps)
    }

    @Test fun stopDuringTheWorkCleansUpFully() = runBlocking {
        val working = CompletableDeferred<Unit>()
        val job = scope.launchRun(EmptyCoroutineContext, {
            result { withFullCleanup({ step("sound back"); step("display closed") }) { working.complete(Unit); awaitCancellation() } }
        }) { step("end $it") }
        working.await()
        job.cancel()
        withTimeout(5_000) { job.join() }
        assertEquals(listOf("sound back", "display closed", "end stopped"), steps)
    }

    @Test fun whenTheServiceEndsTheCleanupStillRunsButNothingIsSent() = runBlocking {
        val working = CompletableDeferred<Unit>()
        val job = scope.launchRun(EmptyCoroutineContext, {
            result { withFullCleanup({ step("sound back") }) { working.complete(Unit); awaitCancellation() } }
        }) { step("sent") }
        working.await()
        scope.cancel()
        withTimeout(5_000) { job.join() }
        assertEquals(listOf("sound back"), steps)
    }
}
