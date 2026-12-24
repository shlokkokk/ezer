package com.shlok.ezer.cap.phone.watch

import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.shlok.ezer.cap.phone.a11y.ScreenAccessibility
import com.shlok.ezer.cap.phone.shell.SharedShell
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.shell.IEzerShell
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Test builds only: watches the main screen from the start of a task until a moment after its end, and writes one file with everything
 * that happened, in the order of time. Android's own log is kept only around the start, the end and every flash.
 * It knows windows, apps and colours, but never keeps a picture or a text of the screen.
 */
class StartWatch private constructor(private val context: Context, private val shared: SharedShell) {
    private val startedAt = System.currentTimeMillis()
    private val lines = ConcurrentLinkedQueue<String>()
    private val changes = Channel<Unit>(Channel.CONFLATED)
    private val done = AtomicBoolean(false)
    private val ending = AtomicBoolean(false)
    private val system = ConcurrentLinkedQueue<String>()
    private val watchingColours = AtomicBoolean(false)
    private val lock = Any()
    @Volatile private var timer: Job? = null
    private var helper: IEzerShell? = null
    private var colours: ParcelFileDescriptor? = null

    private fun begin(appShown: Flow<Boolean>) {
        EzerLog.listener = { lines += it }
        EzerLog.i(TAG, "a task is watched")
        current = this
        listenOnce
        shared.connected()?.let(::onShell)
        scope.launch(Dispatchers.Default) { noteWindows() }
        changes.trySend(Unit)
        timer = scope.launch {
            withTimeoutOrNull(START_MS) { appShown.first { it }; EzerLog.i(TAG, "the first app is open"); delay(AFTER_MS) }
            keepSystem(startedAt - BEFORE_MS)
            delay(MAX_MS - START_MS)
            write()
        }
    }

    /** The colours need the phone helper. It is often there from the first moment, and otherwise as soon as the task has it. */
    fun onShell(shell: IEzerShell) {
        synchronized(lock) {
            if (done.get() || !watchingColours.compareAndSet(false, true)) return
            shared.acquire()
            helper = shell
        }
        scope.launch(Dispatchers.IO) {
            val (w, h) = smallSize()
            val fd = runCatching { shell.watchColours((MAX_MS / 1000).toInt(), w, h) }.getOrNull()
            if (fd == null) return@launch EzerLog.i(TAG, "the colours of the screen cannot be watched on this phone")
            synchronized(lock) { if (done.get()) fd.close() else colours = fd }
            if (done.get()) return@launch
            EzerLog.i(TAG, "the colours of the screen are watched")
            val story = ColourStory()
            runCatching {
                ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().forEachLine { line ->
                    ScreenColours.parse(line)?.let(story::add)?.forEach { note ->
                        val at = System.currentTimeMillis() - (SystemClock.uptimeMillis() - note.atMs)
                        lines += "${EzerLog.stamp(at)} I/$COLOURS: ${note.text}"
                        if (note.flash) flash(at, note.text)
                    }
                }
            }
        }
    }

    private val flashes = ConcurrentLinkedQueue<String>()

    private fun flash(at: Long, text: String) {
        flashes += "${EzerLog.stamp(at)} $text"
        if (flashes.size <= FLASHES_EXPLAINED) scope.launch(Dispatchers.IO) { delay(SETTLE_MS); keepSystem(at - BEFORE_MS) }
    }

    private fun keepSystem(since: Long) {
        val shell = synchronized(lock) { helper } ?: return
        runCatching { shell.runCommand(SystemLines.command(EzerLog.stamp(since)))?.getString("output") }.getOrNull()?.let { system += SystemLines.clean(it) }
    }

    private suspend fun noteWindows() {
        var before = emptyList<String>()
        for (change in changes) {
            val now = ScreenAccessibility.instance.value?.let(::windows) ?: continue
            if (now != before) EzerLog.i(TAG, "windows on the main screen, from the top: ${now.joinToString("; ")}")
            before = now
        }
    }

    private fun windows(service: ScreenAccessibility): List<String> = runCatching {
        val all = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) service.windowsOnAllDisplays.get(Display.DEFAULT_DISPLAY).orEmpty() else service.windows
        all.sortedByDescending { it.layer }.map { w ->
            val at = Rect().also(w::getBoundsInScreen)
            "${kind(w.type)} ${w.root?.packageName ?: "?"} ${at.width()}x${at.height()} at ${at.left},${at.top}"
        }
    }.getOrDefault(emptyList())

    private fun kind(type: Int): String = when (type) {
        AccessibilityWindowInfo.TYPE_APPLICATION -> "app"
        AccessibilityWindowInfo.TYPE_INPUT_METHOD -> "keyboard"
        AccessibilityWindowInfo.TYPE_SYSTEM -> "system"
        AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> "floating"
        else -> "type $type"
    }

    private fun onEvent(service: ScreenAccessibility, event: AccessibilityEvent) {
        val type = event.eventType
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && type != AccessibilityEvent.TYPE_WINDOWS_CHANGED) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && event.displayId != Display.DEFAULT_DISPLAY) return
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) EzerLog.i(TAG, "a page came up: ${event.packageName}, ${event.className}")
        changes.trySend(Unit)
    }

    /** The task ends now. Its apps are put away after this, so the screen is watched a little longer. Safe to call more than once. */
    fun finish() {
        if (!ending.compareAndSet(false, true)) return
        val at = System.currentTimeMillis()
        EzerLog.i(TAG, "the task ends")
        scope.launch(Dispatchers.IO) {
            delay(END_MS)
            keepSystem(at)
            write()
        }
    }

    private fun write() {
        val (shell, fd) = synchronized(lock) {
            if (!done.compareAndSet(false, true)) return
            helper to colours
        }
        current = null
        changes.close()
        timer?.cancel()
        scope.launch(Dispatchers.IO) {
            try {
                runCatching { fd?.close() }
                delay(SETTLE_MS)
                EzerLog.listener = null
                val head = listOf(
                    "A task, ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
                    if (system.isEmpty()) "Android's own log could not be read." else "With Android's own log.",
                    if (flashes.isEmpty()) "No flash was seen." else "Flashes:\n" + flashes.joinToString("\n"), "",
                )
                val file = EzerLog.report((head + SystemLines.inOrder(lines.toList(), system.distinct().sorted())).joinToString("\n", postfix = "\n"))
                EzerLog.i(TAG, "the task was written to ${file?.name}, flashes: ${flashes.size}")
            } finally {
                if (shell != null) shared.release()
                busy.set(false)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun smallSize(): Pair<Int, Int> {
        val size = android.graphics.Point().also { context.getSystemService(WindowManager::class.java).defaultDisplay.getRealSize(it) }
        return smallSize(size.x, size.y)
    }

    companion object {
        private const val TAG = "EzerStart"
        private const val COLOURS = "EzerColours"
        private const val START_MS = 60_000L
        private const val MAX_MS = 20 * 60_000L
        private const val FLASHES_EXPLAINED = 5
        private const val AFTER_MS = 5_000L
        private const val END_MS = 8_000L
        private const val BEFORE_MS = 3_000L
        private const val SETTLE_MS = 300L
        private const val SHORT_SIDE = 72

        /** Not the scope of the task or its service: both can be gone before the file is written. */
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        private val busy = AtomicBoolean(false)
        @Volatile private var current: StartWatch? = null
        private val listenOnce: Unit by lazy { ScreenAccessibility.addEventListener { service, event -> current?.onEvent(service, event) } }

        /** Null outside test builds, and while another task is watched. */
        fun start(context: Context, shared: SharedShell, appShown: Flow<Boolean>): StartWatch? {
            if (!EzerLog.detailed || !busy.compareAndSet(false, true)) return null
            return StartWatch(context.applicationContext, shared).apply { begin(appShown) }
        }

        /** The same shape as the screen, so that nothing is added at its sides. */
        internal fun smallSize(w: Int, h: Int): Pair<Int, Int> {
            val short = minOf(w, h).coerceAtLeast(1)
            fun small(side: Int) = (side.toLong() * SHORT_SIDE / short).toInt().coerceAtMost(256) / 2 * 2
            return small(w) to small(h)
        }
    }
}
