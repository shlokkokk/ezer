package com.shlok.ezer.core.screen.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenMapRenderTest {
    private fun graph(): ScreenGraph {
        val a = ScreenNode(id = "A", app = "x", anchors = mapOf("Main" to 1, "Settings" to 1),
            transitions = mapOf("a-b" to Transition("tap", "Settings", TransitionEffect.NAVIGATED, "B", 1)))
        val b = ScreenNode(id = "B", app = "x", anchors = mapOf("About this device" to 1))
        return ScreenGraph("x", mapOf("A" to a, "B" to b))
    }

    @Test fun renderPositionShowsCurrentScreen() {
        assertEquals("You are on the \"Main, Settings\" screen", ScreenMapRender.renderPosition(graph(), "A"))
    }

    @Test fun renderPositionUnknownIsEmpty() {
        assertEquals("", ScreenMapRender.renderPosition(graph(), null))
        assertEquals("", ScreenMapRender.renderPosition(graph(), "Screen that does not exist"))
    }

    @Test fun renderMapListsScreensAndOutgoingEdges() {
        val s = ScreenMapRender.renderMap(graph(), "A")
        assertTrue(s.contains("Screens (2)"))
        assertTrue(s.contains("Main, Settings"))
        assertTrue(s.contains("About this device"))
        assertTrue(s.contains("Currently on the \"Main, Settings\""))
        assertTrue(s.contains("tap \"Settings\" → About this device"))
    }

    @Test fun renderMapTruncatesToMaxChars() {
        assertTrue(ScreenMapRender.renderMap(graph(), "A", maxChars = 20).length <= 20)
    }

    @Test fun renderMapTruncatesScreenListToMaxScreens() {
        val nodes = (1..15).associate { i ->
            val id = "s$i"
            id to ScreenNode(id = id, app = "x", anchors = mapOf("P${i.toString().padStart(2, '0')}" to 1))
        }
        val g = ScreenGraph("x", nodes)
        val s = ScreenMapRender.renderMap(g, "s1", maxScreens = 12)
        assertTrue(s.contains("Screens (15)"))
        assertFalse(s.contains("P15"))
    }

    @Test fun renderMapEmptyGraphIsEmpty() {
        assertEquals("", ScreenMapRender.renderMap(ScreenGraph("x", emptyMap()), null))
    }

    @Test fun renderMapForRecognizesCurrentScreen() {
        val s = ScreenMapRender.renderMapFor(graph(), setOf("Main", "Settings"))
        assertTrue(s!!.contains("Currently on the \"Main, Settings\""))
        assertTrue(s.contains("tap \"Settings\" → About this device"))
    }

    @Test fun renderMapForUnrecognizedGivesListOnly() {
        val s = ScreenMapRender.renderMapFor(graph(), setOf("Other words here"))
        assertTrue(s!!.contains("Screens (2)"))
        assertFalse(s.contains("Now on"))
    }

    @Test fun renderMapForNullGraphIsNull() {
        assertEquals(null, ScreenMapRender.renderMapFor(null, setOf("Main")))
        assertEquals(null, ScreenMapRender.renderMapFor(ScreenGraph("x", emptyMap()), setOf("Main")))
    }

    @Test fun renderMapForUnreadScreenIsNull() {
        assertEquals(null, ScreenMapRender.renderMapFor(graph(), null))
    }
}
