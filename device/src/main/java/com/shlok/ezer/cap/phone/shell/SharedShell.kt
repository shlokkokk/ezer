package com.shlok.ezer.cap.phone.shell

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.Job

class SharedShell(private val onMain: (() -> Unit) -> Unit = ::onMainThread, private val create: () -> ShellBinding) {
    private var connection: ShellBinding? = null
    private var users = 0

    @Synchronized
    fun acquire(): ShellBinding {
        val c = connection ?: create().also { connection = it }
        if (users++ == 0) onMain { c.bind() }
        return c
    }

    @Synchronized
    fun release() {
        check(users > 0) { "release without acquire" }
        if (--users == 0) {
            val c = connection
            onMain { synchronized(this) { if (users == 0) c?.unbind() } }
        }
    }

    /** The helper when it is connected right now. Asking does not connect it. */
    @Synchronized
    fun connected(): com.shlok.ezer.shell.IEzerShell? = connection?.shell?.value

    /** Counts [job] as a user until it has ended, also when it is cancelled before it starts. */
    fun holdFor(job: Job) {
        acquire()
        job.invokeOnCompletion { release() }
    }

    @Synchronized
    fun reconnect() {
        connection?.takeIf { users > 0 }?.reconnect()
    }
}

private fun onMainThread(block: () -> Unit) {
    val main = Looper.getMainLooper()
    if (Looper.myLooper() == main) block() else Handler(main).post(block)
}
