package com.shlok.ezer.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import com.shlok.ezer.voice.ui.VoiceCopy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Where the finger was let go: send the words, put them in the box to edit, or drop them. */
enum class TalkDrop {
    Send, Edit, Cancel;

    companion object {
        fun at(x: Float, y: Float, cancel: Rect, edit: Rect, slopPx: Int): TalkDrop {
            fun Rect.hit() = !isEmpty && x >= left - slopPx && x <= right + slopPx && y >= top - slopPx && y <= bottom + slopPx
            return when {
                cancel.hit() -> Cancel
                edit.hit() -> Edit
                else -> Send
            }
        }
    }
}

internal class VoiceWait(private val scope: CoroutineScope, private val onTimeout: () -> Unit) {
    private var job: Job? = null

    fun arm(ms: Long) {
        cancel()
        job = scope.launch {
            delay(ms)
            onTimeout()
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
    }
}

internal class HoldTalk(
    private val context: Context,
    private val voice: () -> VoiceSource,
    private val scope: CoroutineScope,
    private val onResult: (TalkDrop, HoldToTalk.State) -> Unit,
    
    private val micGranted: () -> Boolean = { context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED },
) {
    
    sealed interface Begin {
        data object Started : Begin
        data object NoPermission : Begin
        data class Unavailable(val why: SpeechEngineSpec.Why) : Begin
    }

    val hold = HoldToTalk(clock = SystemClock::elapsedRealtime, maxMs = MAX_MS, minMs = MIN_TOTAL_MS - HOLD_MS)

    
    var active by mutableStateOf(false)
        private set
    
    var released by mutableStateOf(false)
        private set
    var byTouch by mutableStateOf(true)
        private set
    var aim by mutableStateOf(TalkDrop.Send)
        private set
    var title by mutableStateOf("")
    var engine by mutableStateOf("")
        private set

    
    var cancelAt = Rect.Zero
    var editAt = Rect.Zero

    private var drop: TalkDrop? = null
    private var collector: Job? = null
    private var ticker: Job? = null
    private var watcher: Job? = null
    
    private val watchdog = VoiceWait(scope) {
        if (!active || !released) return@VoiceWait
        val at = drop ?: aim
        abort()
        onResult(at, HoldToTalk.State.Problem(null))
    }
    private var waitMs = WAIT_PROVIDER_MS
    private var startedAt = 0L

    
    fun begin(title: String, byTouch: Boolean): Begin {
        if (active && !released) return Begin.Started
        val source = voice()
        val spec = source.spec()
        if (spec is SpeechEngineSpec.Unavailable) return Begin.Unavailable(spec.why)
        if (!micGranted()) return Begin.NoPermission
        if (active) stop()
        hold.reset()
        val session = source.start()
        this.title = title
        this.byTouch = byTouch
        engine = VoiceCopy.engine(spec)
        waitMs = when (spec) {
            is SpeechEngineSpec.System -> WAIT_SYSTEM_MS
            is SpeechEngineSpec.Provider -> WAIT_PROVIDER_MS
            else -> WAIT_STREAM_MS
        }
        aim = TalkDrop.Send
        drop = null
        released = false
        cancelAt = Rect.Zero
        editAt = Rect.Zero
        startedAt = SystemClock.elapsedRealtime()
        hold.press(session)
        active = true
        val endOf = if (!byTouch && spec !is SpeechEngineSpec.System) SpeechEndDetector() else null
        collector = scope.launch {
            session.events.collect {
                hold.onEvent(it)
                if (it is SpeechEvent.Level && endOf?.onLevel(it.value, SystemClock.elapsedRealtime()) == true) finish(TalkDrop.Send)
            }
        }
        watcher = scope.launch {
            hold.state.collect { s ->
                if (s is HoldToTalk.State.Listening && s.ended && !this@HoldTalk.byTouch) finish(TalkDrop.Send)
                if (s is HoldToTalk.State.Done || s is HoldToTalk.State.Problem) {
                    val d = drop ?: aim
                    stop()
                    hold.reset()
                    onResult(d, s)
                }
            }
        }
        ticker = scope.launch {
            while (active && !released) {
                delay(TICK_MS)
                val unlimited = (hold.state.value as? HoldToTalk.State.Listening)?.unlimited == true
                if (!unlimited && SystemClock.elapsedRealtime() - startedAt >= MAX_MS) finish(aim) else hold.tick()
            }
        }
        return Begin.Started
    }

    
    fun move(x: Float, y: Float, slopPx: Int) {
        if (!active || released || !byTouch) return
        aim = TalkDrop.at(x, y, cancelAt, editAt, slopPx)
        hold.armCancel(aim == TalkDrop.Cancel)
    }

    
    fun finish(at: TalkDrop) {
        if (!active || released) return
        if (at == TalkDrop.Cancel) {
            abort()
            return
        }
        aim = at
        drop = at
        released = true
        hold.armCancel(false)
        hold.release()
        armWatchdog()
    }

    
    private fun armWatchdog() {
        if (!active || !released) return
        watchdog.arm(waitMs)
    }

    
    fun abort() {
        stop()
        hold.dispose()
    }

    private fun stop() {
        active = false
        released = false
        drop = null
        ticker?.cancel()
        ticker = null
        watcher?.cancel()
        watcher = null
        collector?.cancel()
        collector = null
        watchdog.cancel()
    }

    companion object {
        
        const val HOLD_MS = 400L
        
        const val MIN_TOTAL_MS = 500L
        const val MAX_MS = 60_000L
        private const val TICK_MS = 100L
        
        private const val WAIT_SYSTEM_MS = 8_000L
        private const val WAIT_STREAM_MS = 25_000L
        private const val WAIT_PROVIDER_MS = 35_000L
    }
}
