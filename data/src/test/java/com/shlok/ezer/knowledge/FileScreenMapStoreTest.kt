package com.shlok.ezer.knowledge

import com.shlok.ezer.core.engine.screen.map.ScreenGraph
import com.shlok.ezer.core.engine.screen.map.ScreenNode
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileScreenMapStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun node(id: String) = ScreenNode(id = id, app = "com.example.app", anchors = mapOf(id to 1))
    private fun graph(vararg ids: String) = ScreenGraph("com.example.app", ids.associate { it to node(it) })

    @Test fun roundTrip() {
        val store = FileScreenMapStore(tmp.root)
        val g = graph("A", "B")
        store.save("com.example.app", g)
        assertEquals(g, store.load("com.example.app"))
    }

    @Test fun loadMissingReturnsNull() {
        assertNull(FileScreenMapStore(tmp.root).load("com.nope"))
    }

    @Test fun corruptFileReturnsNullNotThrow() {
        val store = FileScreenMapStore(tmp.root)
        store.save("com.example.app", graph("A"))
        val f = File(tmp.root, "knowledge/apps/com.example.app/screens.json")
        f.writeText("{ no it is not json")
        assertNull(store.load("com.example.app"))
    }

    @Test fun atomicWriteLeavesNoTempAndReplacesWholeFile() {
        val store = FileScreenMapStore(tmp.root)
        store.save("com.example.app", graph("A"))
        val dir = File(tmp.root, "knowledge/apps/com.example.app")
        assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
        store.save("com.example.app", graph("B"))
        assertEquals(setOf("B"), store.load("com.example.app")!!.nodes.keys)
    }

    @Test fun appsListsSavedApps() {
        val store = FileScreenMapStore(tmp.root)
        store.save("com.a", ScreenGraph("com.a", emptyMap()))
        store.save("com.b", ScreenGraph("com.b", emptyMap()))
        assertEquals(setOf("com.a", "com.b"), store.apps().toSet())
    }
}
