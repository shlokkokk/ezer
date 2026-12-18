package com.shlok.ezer.task

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimationHoldTest {
    private class FakeSettings(vararg start: Pair<String, String?>) : GlobalSettingPort {
        val values = mutableMapOf(*start)
        var failWrites = false
        override fun read(key: String) = values[key]
        override fun write(key: String, value: String?): Boolean {
            if (failWrites) return false
            if (value == null) values.remove(key) else values[key] = value
            return true
        }
    }

    private val w = "window_animation_scale"
    private val t = "transition_animation_scale"
    private val a = "animator_duration_scale"

    
    @Test fun restoreWritesOriginalsBack() {
        val s = FakeSettings(w to "0", t to "0", a to "0")
        val store = MemoryMarker().apply { save(mapOf(w to "1.0", t to "0.5", a to null)) }
        val hold = AnimationHold(s, store)
        assertTrue(hold.holding)
        assertTrue(hold.restore())
        assertEquals(mapOf(w to "1.0", t to "0.5"), s.values)
        assertNull(store.load())
        assertFalse(hold.holding)
    }

    
    @Test fun noRecordIsLeftAlone() {
        val s = FakeSettings(w to "0", t to "0.0", a to "0")
        val hold = AnimationHold(s, MemoryMarker())
        assertFalse(hold.holding)
        assertTrue(hold.restore())
        assertEquals(mapOf(w to "0", t to "0.0", a to "0"), s.values)
    }

    
    @Test fun failedRestoreStaysForLaterAndUserChangesWin() {
        val s = FakeSettings(w to "1.5", t to "0", a to "0")
        val store = MemoryMarker().apply { save(mapOf(w to "1", t to "1", a to "1")) }
        val hold = AnimationHold(s, store)
        s.failWrites = true
        assertFalse(hold.restore())
        assertEquals(mapOf(t to "1", a to "1"), store.load())
        s.failWrites = false
        assertTrue(hold.restore())
        assertEquals(mapOf(w to "1.5", t to "1", a to "1"), s.values)
        assertNull(store.load())
    }
}
