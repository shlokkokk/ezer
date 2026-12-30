package com.shlok.ezer.cap.phone.setup

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex

/** Where starting Shizuku for the user has got to. */
enum class ShizukuStart {
    Idle,

    /** The user wants it, and phone control has to be connected first. It goes on by itself then. */
    Waiting,
    Working,
    Failed,
}

/**
 * Starts Shizuku with its own start command, the one its manual gives for a computer. Ezer runs it through the connection it
 * already has, so the user does not have to pair a second time. Only on a tap: nothing here starts it unasked.
 */
class ShizukuStarter internal constructor(
    private val installed: () -> Files?,
    private val running: () -> Boolean,
    private val connected: () -> Boolean,
    private val run: suspend (String) -> Unit,
    private val onStarted: () -> Unit,
) {
    /** The program inside the installed app, and the installed app itself. */
    data class Files(val program: String, val apk: String)

    private val _state = MutableStateFlow(ShizukuStart.Idle)
    val state: StateFlow<ShizukuStart> = _state.asStateFlow()
    private val once = Mutex()

    /** Starts it now, or as soon as phone control is connected. */
    suspend fun start() {
        if (!once.tryLock()) return
        try {
            if (running()) {
                _state.value = ShizukuStart.Idle
                return
            }
            if (!connected()) {
                _state.value = ShizukuStart.Waiting
                return
            }
            _state.value = ShizukuStart.Working
            _state.value = if (tryAll()) ShizukuStart.Idle else ShizukuStart.Failed
        } catch (e: CancellationException) {
            _state.value = ShizukuStart.Idle
            throw e
        } finally {
            once.unlock()
        }
        if (running()) onStarted()
    }

    suspend fun onConnected() {
        if (_state.value == ShizukuStart.Waiting) start()
    }

    /** The user left without going on, so a connection made later for something else does not start it. */
    fun forget() {
        _state.compareAndSet(ShizukuStart.Waiting, ShizukuStart.Idle)
        _state.compareAndSet(ShizukuStart.Failed, ShizukuStart.Idle)
    }

    private suspend fun tryAll(): Boolean {
        val files = installed() ?: return false
        for (command in commands(files)) {
            try { run(command) } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
            repeat(LOOKS) {
                if (running()) return true
                delay(LOOK_MS)
            }
        }
        return running()
    }

    companion object {
        /** Written by versions before 13.6, and named in the manual. */
        private const val SCRIPT = "/sdcard/Android/data/${ShizukuController.SHIZUKU_PACKAGE}/start.sh"
        private const val LOOKS = 24
        private const val LOOK_MS = 250L

        /** The current way first. A script can be left over from an older version. */
        internal fun commands(files: Files): List<String> = listOf(
            quiet("${quoted(files.program)} --apk=${quoted(files.apk)}", files.program),
            quiet("sh ${quoted(SCRIPT)}", SCRIPT),
        )

        // What it starts stays running and would keep the output open, so nothing would ever come back.
        private fun quiet(command: String, needs: String) = "[ -f ${quoted(needs)} ] && $command </dev/null >/dev/null 2>&1"
        private fun quoted(text: String) = "'" + text.replace("'", "'\\''") + "'"
    }
}
