package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.SkipNode
import com.shlok.ezer.core.screen.uistate.SkipScan
import com.shlok.ezer.core.screen.uistate.SplashMemory
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Looks for the skip button while an app starts, first with the task waiting and then beside it. */
object SplashAdSkipper {
    const val POLL_MS: Long = 100
    const val MIN_GAP_MS: Long = 40
    /** How long an ad may take to show up. */
    const val APPEAR_MS: Long = 4_000
    /** A second ad may follow the first. */
    const val AFTER_TAP_MS: Long = 1_200
    const val MAX_TAPS: Int = 3
    /** A page with this much on it is the app itself. */
    const val LOADED_ELEMENTS: Int = 25
    const val MAX_MS: Long = 5_000
    const val LINGER_MS: Long = 600
    const val COUNT_BUDGET_MS: Long = 250
    const val THOROUGH_EVERY: Int = 3
    const val TAP_SETTLE_MS: Long = 500
    const val MAX_OCR: Int = 2
    const val OCR_AFTER_SPARSE_MS: Long = 1_000
    const val OCR_TIMEOUT_MS: Long = 1_500
    const val WATCH_MS: Long = 6_000
    const val WATCH_POLL_MS: Long = 200
    const val WATCH_TAPS: Int = 2

    data class Result(val tapped: List<SplashAd.Target>)

    interface Port {
        suspend fun skipScan(thorough: Boolean, ids: List<String>): SkipScan?
        val memory: SplashMemory
        suspend fun clickSkip(key: Int): Boolean
        suspend fun tap(x: Int, y: Int)
        suspend fun settle(ms: Long)
        fun changes(): Flow<Unit>
    }

    fun port(screen: ScreenPort): Port = object : Port {
        override suspend fun skipScan(thorough: Boolean, ids: List<String>) = screen.skipScan(thorough, ids)
        override val memory get() = screen.splashMemory
        override suspend fun clickSkip(key: Int) = screen.clickSkip(key)
        override suspend fun tap(x: Int, y: Int) { screen.tapSkip(x, y) }
        override suspend fun settle(ms: Long) = delay(ms)
        override fun changes() = screen.uiChanges()
    }

    /** Sleeps until the screen changes or the time is up, but never looks twice in one moment. */
    class Waker(scope: CoroutineScope, changes: Flow<Unit>, private val time: TimeSource = TimeSource.Monotonic) {
        private val changed = Channel<Unit>(Channel.CONFLATED)
        private val job: Job = scope.launch {
            try { changes.collect { changed.trySend(Unit) } } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
        private var last: TimeMark? = null

        suspend fun next(ms: Long) {
            val from = time.markNow()
            withTimeoutOrNull(ms) { changed.receive() }
            val gap = MIN_GAP_MS - minOf(from.elapsedNow().inWholeMilliseconds, last?.elapsedNow()?.inWholeMilliseconds ?: MIN_GAP_MS)
            if (gap > 0) delay(gap)
            last = time.markNow()
        }

        fun close() { job.cancel() }
    }

    /** The buttons that worked in this app before. They are asked for by name, which is quicker than reading everything. */
    class Recall(private val memory: SplashMemory, private val pkg: String) {
        private val known = memory.ids(pkg)
        private var pending: String? = null

        fun ids(): List<String> = known

        fun tapped(node: SkipNode) { pending = node.id?.takeIf { ":id/" in it } }

        /** It worked if the button is gone and the app still there. A banner leads to another app instead. */
        fun seen(scan: SkipScan) {
            val id = pending ?: return
            if (scan.packageName == null) return
            if (scan.packageName == pkg) {
                if (scan.nodes.any { it.id == id }) return
                memory.remember(pkg, id)
            }
            pending = null
        }
    }

    /** One button after the other. What accessibility could not press gets a finger. */
    private class Presser(private val port: Port, private val pkg: String, private val recall: Recall) {
        val tapped = ArrayList<SplashAd.Target>()
        private var last: SkipNode? = null
        private var touched = false

        fun gone(scan: SkipScan) = recall.seen(scan)

        /** True: something was pressed. */
        suspend fun press(scan: SkipScan): Boolean {
            recall.seen(scan)
            val node = SplashAd.pick(scan, pkg) ?: return false
            val again = last?.let { it.key == node.key && it.id == node.id && it.bounds == node.bounds } == true
            if (again && touched) return false
            if (again || !port.clickSkip(node.key)) {
                port.tap(node.centerX, node.centerY)
                touched = true
            } else touched = false
            if (!again) tapped += SplashAd.Target(node.centerX, node.centerY, node.text.ifBlank { node.id.orEmpty() }, "a11y")
            last = node
            recall.tapped(node)
            return true
        }
    }

    fun watch(scope: CoroutineScope, screen: ScreenPort, pkg: String, onTap: (SplashAd.Target) -> Unit = {}): Job = watch(scope, port(screen), pkg, WATCH_MS, onTap)

    /** Beside the task, for an ad that comes late. */
    fun watch(scope: CoroutineScope, port: Port, pkg: String, ms: Long = WATCH_MS, onTap: (SplashAd.Target) -> Unit = {}): Job = scope.launch {
        val waker = Waker(this, port.changes())
        try {
            val presser = Presser(port, pkg, Recall(port.memory, pkg))
            withTimeoutOrNull(ms) {
                var round = 0
                while (true) {
                    val scan = port.skipScan(round++ % THOROUGH_EVERY == 0, port.memory.ids(pkg)) ?: break
                    if (scan.packageName != null && scan.packageName != pkg) break
                    val before = presser.tapped.size
                    if (before >= WATCH_TAPS) { presser.gone(scan); break }
                    val pressed = presser.press(scan)
                    if (presser.tapped.size > before) onTap(presser.tapped.last())
                    if (pressed) port.settle(TAP_SETTLE_MS)
                    waker.next(WATCH_POLL_MS)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The task goes on without it, such as when an app comes to the front that Ezer may not look at.
        } finally {
            waker.close()
        }
    }

    /** Before the task sees the app. Ends as soon as the app itself is there. */
    suspend fun run(screen: ScreenPort, pkg: String, log: (String) -> Unit = {}, time: TimeSource = TimeSource.Monotonic): Result {
        // A job of its own, so that watching for changes ends with it.
        val inner = SupervisorJob(coroutineContext.job)
        try {
            return look(screen, pkg, CoroutineScope(coroutineContext + inner), log, time)
        } finally {
            inner.cancel()
        }
    }

    private suspend fun look(screen: ScreenPort, pkg: String, scope: CoroutineScope, log: (String) -> Unit, time: TimeSource): Result {
        val waker = Waker(scope, screen.uiChanges(), time)
        val start = time.markNow()
        val port = port(screen)
        val recall = Recall(port.memory, pkg)
        val presser = Presser(port, pkg, recall)
        val now = { start.elapsedNow().inWholeMilliseconds }
        var until = APPEAR_MS
        var loadedAt = -1L
        var sparseAt = -1L
        var ocr = 0
        var reading: Deferred<SplashAd.Target?>? = null
        var round = 0
        while (now() < until) {
            val scan = port.skipScan(round++ % THOROUGH_EVERY == 0, recall.ids())
            if (presser.tapped.size >= MAX_TAPS) { scan?.let(presser::gone); break }
            if (scan != null && presser.press(scan)) {
                reading?.cancel(); reading = null
                log("skip ${presser.tapped.last()}")
                port.settle(TAP_SETTLE_MS)
                until = minOf(MAX_MS, now() + AFTER_TAP_MS)
                loadedAt = -1; sparseAt = -1
                continue
            }
            val content = withTimeoutOrNull(COUNT_BUDGET_MS) { screen.pageContent(LOADED_ELEMENTS) }
            // This screen cannot be looked at, so waiting would change nothing.
            if (scan == null && content == null) break
            val here = scan?.packageName == pkg
            loadedAt = if (here && content != null && content >= LOADED_ELEMENTS) (if (loadedAt < 0) now() else loadedAt) else -1
            if (loadedAt >= 0 && now() - loadedAt >= LINGER_MS) break
            sparseAt = if (here && content != null && content < SplashAd.OCR_PAGE_ELEMENTS) (if (sparseAt < 0) now() else sparseAt) else -1
            if (sparseAt < 0) { reading?.cancel(); reading = null }
            // Reading the picture takes a while. An ad that is no picture is found meanwhile.
            if (reading?.isCompleted == true) {
                val found = reading.await()
                reading = null
                if (found != null) {
                    log("skip $found")
                    port.tap(found.x, found.y)
                    presser.tapped += found
                    port.settle(TAP_SETTLE_MS)
                    until = minOf(MAX_MS, now() + AFTER_TAP_MS)
                    sparseAt = -1
                }
            } else if (reading == null && sparseAt >= 0 && ocr < MAX_OCR && now() - sparseAt >= OCR_AFTER_SPARSE_MS) {
                ocr++
                sparseAt = now()
                reading = scope.async { read(screen)?.let { SplashAd.findInText(it, scan!!.width, scan.height) } }
            }
            waker.next(POLL_MS)
        }
        return Result(presser.tapped)
    }

    private suspend fun read(screen: ScreenPort) =
        try { withTimeoutOrNull(OCR_TIMEOUT_MS.milliseconds) { screen.readVisibleText() } } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
}
