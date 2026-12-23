package com.shlok.ezer.settings

import com.shlok.ezer.platform.MemoryPrefs
import com.shlok.ezer.capsule.CapsuleIdleOpacity
import com.shlok.ezer.capsule.CapsuleMode
import com.shlok.ezer.capsule.CapsulePrefs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class FeatureFlagsCapsuleTest {
    @Test fun capsuleDefaultsToAlways() {
        assertEquals(CapsuleMode.Always, CapsulePrefs(MemoryPrefs()).capsuleMode())
    }

    @Test fun capsuleChoiceIsKeptAndUnknownFallsBack() {
        val prefs = MemoryPrefs()
        CapsulePrefs(prefs).setCapsuleMode(CapsuleMode.Off)
        assertEquals(CapsuleMode.Off, CapsulePrefs(prefs).capsuleMode())
        prefs.edit().putString("capsule_mode", "Sometimes").commit()
        assertEquals(CapsuleMode.Always, CapsulePrefs(prefs).capsuleMode())
    }

    @Test fun changesEmitCurrentThenEachChange() = runTest {
        val flags = CapsulePrefs(MemoryPrefs())
        assertEquals(CapsuleMode.Always, flags.capsuleModeChanges().first())
        val seen = mutableListOf<CapsuleMode>()
        val job = launch { flags.capsuleModeChanges().take(2).toList(seen) }
        runCurrent()
        flags.setCapsuleMode(CapsuleMode.Off)
        job.join()
        assertEquals(listOf(CapsuleMode.Always, CapsuleMode.Off), seen)
    }

    @Test fun idleOpacitySnapsPersistsAndEmits() = runTest {
        val prefs = MemoryPrefs()
        val flags = CapsulePrefs(prefs)
        assertEquals(CapsuleIdleOpacity.P40, flags.capsuleIdleOpacity())
        assertEquals(CapsuleIdleOpacity.P20, CapsuleIdleOpacity.snap(0))
        assertEquals(CapsuleIdleOpacity.P40, CapsuleIdleOpacity.snap(55))
        assertEquals(CapsuleIdleOpacity.P70, CapsuleIdleOpacity.snap(56))
        assertEquals(CapsuleIdleOpacity.P100, CapsuleIdleOpacity.snap(1000))
        flags.setCapsuleIdleOpacity(CapsuleIdleOpacity.P70)
        assertEquals(CapsuleIdleOpacity.P70, CapsulePrefs(prefs).capsuleIdleOpacity())
        prefs.edit().putInt("capsule_idle_opacity", 41).commit()
        assertEquals(CapsuleIdleOpacity.P40, CapsulePrefs(prefs).capsuleIdleOpacity())

        val seen = mutableListOf<CapsuleIdleOpacity>()
        val job = launch { flags.capsuleIdleOpacityChanges().take(2).toList(seen) }
        runCurrent()
        flags.setCapsuleIdleOpacity(CapsuleIdleOpacity.P100)
        job.join()
        assertEquals(listOf(CapsuleIdleOpacity.P40, CapsuleIdleOpacity.P100), seen)
    }
}
