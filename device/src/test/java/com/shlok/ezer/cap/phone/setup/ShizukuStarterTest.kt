package com.shlok.ezer.cap.phone.setup

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ShizukuStarterTest {
    private var files: ShizukuStarter.Files? = ShizukuStarter.Files("/data/app/a b/lib/arm64/libshizuku.so", "/data/app/a b/base.apk")
    private var running = false
    private var connected = true
    private var asked = 0
    private val ran = mutableListOf<String>()
    private var worksAt = 1
    private val starter = ShizukuStarter({ files }, { running }, { connected }, { ran += it; if (ran.size == worksAt) running = true }, { asked++ })

    @Test
    fun theProgramOfTheInstalledVersionIsStartedAndAsksOnce() = runTest {
        starter.start()
        assertEquals(1, ran.size)
        assertTrue(ran[0], "'/data/app/a b/lib/arm64/libshizuku.so' --apk='/data/app/a b/base.apk' </dev/null >/dev/null 2>&1" in ran[0])
        assertEquals(ShizukuStart.Idle, starter.state.value)
        assertEquals(1, asked)
    }

    @Test
    fun anOlderVersionIsStartedThroughItsScript() = runTest {
        worksAt = 2
        starter.start()
        assertTrue(ran[1], "/Android/data/moe.shizuku.privileged.api/start.sh" in ran[1])
        assertEquals(ShizukuStart.Idle, starter.state.value)
    }

    @Test
    fun whatDoesNotStartIsSaid() = runTest {
        worksAt = 9
        starter.start()
        assertEquals(ShizukuStart.Failed, starter.state.value)
        assertEquals(0, asked)
        files = null
        starter.start()
        assertEquals("nothing to run when it is gone", 2, ran.size)
    }

    @Test
    fun withoutAConnectionItWaitsForOneAndGoesOnByItself() = runTest {
        connected = false
        starter.start()
        assertEquals(ShizukuStart.Waiting, starter.state.value)
        assertEquals(0, ran.size)
        connected = true
        starter.onConnected()
        assertTrue(running)
        assertEquals(1, asked)
    }

    @Test
    fun aConnectionNobodyAskedForStartsNothing() = runTest {
        starter.onConnected()
        connected = false
        starter.start()
        starter.forget()
        connected = true
        starter.onConnected()
        assertEquals(0, ran.size)
    }

    @Test
    fun twoTapsStartItOnce() = runTest {
        worksAt = 9
        launch { starter.start() }
        launch { starter.start() }
        advanceUntilIdle()
        assertEquals(2, ran.size)
    }
}
