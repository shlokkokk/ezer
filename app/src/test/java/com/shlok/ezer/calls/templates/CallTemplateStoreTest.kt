package com.shlok.ezer.calls.templates

import com.shlok.ezer.core.calls.PhoneCallScene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CallTemplateStoreTest {
    private class Backend : CallTemplateBackend {
        var value: String? = null
        var writable = true
        override fun read() = value
        override fun write(value: String): Boolean {
            if (writable) this.value = value
            return writable
        }
    }

    @Test fun startsEmptyAndHasNoBuiltInTemplates() {
        val store = CallTemplateStore(Backend())
        assertTrue(store.load())
        assertEquals(emptyList<CallTemplate>(), store.items.value)
        assertEquals(emptyList<Any>(), store.forAgent())
    }

    @Test fun savedTemplatesSurviveRecreationAndReachTheAgent() {
        val backend = Backend()
        var n = 0
        val store = CallTemplateStore(backend) { "t${++n}" }
        val saved = store.save(CallTemplate("", "  book a table  ", " book Friday night for two ", PhoneCallScene.Restaurant.id, "13800000000", "the place downstairs"))
        assertEquals("t1", saved.id)
        assertEquals("book a table", saved.name)
        val again = CallTemplateStore(backend)
        assertTrue(again.load())
        assertEquals(listOf(saved), again.items.value)
        val forAgent = again.forAgent().single()
        assertEquals(PhoneCallScene.Restaurant, forAgent.scene)
        assertEquals("13800000000", forAgent.number)
    }

    @Test fun unknownSceneIsDroppedAndContactNeedsANumber() {
        val store = CallTemplateStore(Backend())
        val row = store.save(CallTemplate("", "call the police", "dial 110", scene = "110", contact = "someone"))
        assertEquals("", row.scene)
        assertEquals("", row.contact)
    }

    @Test fun invalidOrUnsavedTemplatesAreRejected() {
        val backend = Backend()
        val store = CallTemplateStore(backend)
        assertThrows(IllegalArgumentException::class.java) { store.save(CallTemplate("", " ", "task")) }
        assertThrows(IllegalArgumentException::class.java) { store.save(CallTemplate("", "named one", "r".repeat(401))) }
        backend.writable = false
        assertThrows(IllegalStateException::class.java) { store.save(CallTemplate("", "named one", "task")) }
        assertEquals(emptyList<CallTemplate>(), store.items.value)
    }

    @Test fun unreadableStorageIsNeverOverwritten() {
        val backend = Backend().apply { value = "bad json" }
        val store = CallTemplateStore(backend)
        assertThrows(IllegalStateException::class.java) { store.save(CallTemplate("", "named one", "task")) }
        assertEquals("bad json", backend.value)
        assertTrue(store.loadFailed.value)
        assertEquals(emptyList<Any>(), store.forAgent())
    }
}
