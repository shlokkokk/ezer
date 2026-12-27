package com.shlok.ezer.frontdesk

import com.shlok.ezer.core.engine.memory.MemoryItem
import com.shlok.ezer.core.engine.memory.MemoryKind
import com.shlok.ezer.core.engine.memory.MemorySource
import com.shlok.ezer.core.engine.memory.MemoryStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch

class AppDeskMemoryTest {
    private fun item(id: String, content: String, keywords: List<String> = emptyList()) =
        MemoryItem(id, MemoryKind.preference, content, keywords, MemorySource("manual", atMs = 1), MemoryStatus.active, createdAt = 1, updatedAt = 1)

    @Test fun recallsMatchingItems() = runBlocking {
        val memory = AppDeskMemory({ listOf(item("a", "likes window seats", listOf("seat")), item("b", "lives in Shanghai")) })
        assertEquals("- likes window seats", memory.recall("book a window seat"))
    }

    @Test fun nothingFoundIsNull() = runBlocking {
        assertNull(AppDeskMemory({ listOf(item("a", "lives in Shanghai")) }).recall("weather"))
    }

    @Test fun totalLengthIsCapped() = runBlocking {
        val items = (1..5).map { item("i$it", "seat preference no. ${it} entries" + "q".repeat(600), listOf("seat")) }
        val text = AppDeskMemory({ items }).recall("seat")!!
        assertTrue(text.length <= DESK_MEMORY_MAX_CHARS)
        assertTrue(text.isNotEmpty())
    }

    @Test fun hungLookupTimesOut() = runBlocking {
        val never = CountDownLatch(1)
        val memory = AppDeskMemory({ never.await(); emptyList() }, timeoutMs = 200)
        assertNull(memory.recall("seat"))
    }
}
