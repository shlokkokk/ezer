package com.shlok.ezer.task

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The job of one run. Stop cancels it, at any moment: before its first line, during [work], or while the result is delivered.
 * [work] turns that into a result itself, and [finish] always follows, because it gives the run's place and notification back.
 * Only when [this] scope has ended is [finish] left to its own fate: then the service is gone and recovery takes over.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> CoroutineScope.launchRun(context: CoroutineContext, work: suspend () -> T, finish: suspend (T) -> Unit): Job {
    val service = this
    // ATOMIC: a plain launch that is cancelled before it starts never runs, and the run would count as running for ever.
    return launch(context, CoroutineStart.ATOMIC) {
        val result = work()
        if (service.isActive) withContext(NonCancellable) { finish(result) } else finish(result)
    }
}

/** [cleanup] runs to its end also when the job is cancelled before or during it, and a result of [work] is not lost by that. */
internal suspend fun <T> withFullCleanup(cleanup: suspend () -> Unit, work: suspend () -> T): T = try {
    work()
} finally {
    withContext(NonCancellable) { cleanup() }
}
