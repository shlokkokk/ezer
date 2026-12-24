package com.shlok.ezer.cap.phone.shell

import com.shlok.ezer.shell.IEzerShell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Test

class SharedShellTest {
    private class Binding : ShellBinding {
        val steps = mutableListOf<String>()
        override val shell = MutableStateFlow<IEzerShell?>(null)
        override val dropped = MutableStateFlow(false)
        override fun bind() { steps += "bind" }
        override fun unbind() { steps += "unbind" }
        override fun reconnect() { steps += "reconnect" }
    }

    private val binding = Binding()
    private val posted = ArrayDeque<() -> Unit>()
    private val shared = SharedShell(onMain = { posted += it }) { binding }
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)

    private fun steps(): List<String> { while (posted.isNotEmpty()) posted.removeFirst()(); return binding.steps.toList() }

    @Test fun aTaskThatEndsDuringACallLeavesTheHelperAlone() {
        val call = scope.launch { awaitCancellation() }
        shared.holdFor(call)
        shared.acquire(); shared.release()
        assertEquals(listOf("bind"), steps())
        call.cancel()
        assertEquals(listOf("bind", "unbind"), steps())
    }

    @Test fun aCallThatEndsDuringATaskLeavesTheHelperAlone() {
        shared.acquire()
        val call = scope.launch { awaitCancellation() }
        shared.holdFor(call); call.cancel()
        assertEquals(listOf("bind"), steps())
        shared.release()
        assertEquals(listOf("bind", "unbind"), steps())
    }

    @Test fun aCallCancelledBeforeItStartedHoldsNothing() {
        val call = scope.launch(start = CoroutineStart.LAZY) { error("never runs") }
        shared.holdFor(call); call.cancel()
        assertEquals(listOf("bind", "unbind"), steps())
    }
}
