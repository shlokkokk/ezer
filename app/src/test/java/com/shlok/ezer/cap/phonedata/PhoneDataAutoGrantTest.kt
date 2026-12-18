package com.shlok.ezer.cap.phonedata

import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneDataAutoGrantTest {
    
    @Test
    fun grantsEachTimeHelperBecomesRunning() = runBlocking {
        var grants = 0
        val flow = flowOf(
            BuiltinShellStatus.NotPaired, BuiltinShellStatus.Connecting, BuiltinShellStatus.Running,
            BuiltinShellStatus.Running, BuiltinShellStatus.Connecting, BuiltinShellStatus.Running,
        )
        PhoneDataAutoGrant.watch(flow) { grants++ }
        assertEquals(2, grants)
    }

    
    @Test
    fun survivesFailures() = runBlocking {
        var calls = 0
        PhoneDataAutoGrant.watch(
            flowOf(BuiltinShellStatus.Running, BuiltinShellStatus.Connecting, BuiltinShellStatus.Running),
        ) { calls++; error("shell gone") }
        assertEquals(2, calls)
    }
}
