package com.shlok.ezer.core.engine.screen.map

import com.shlok.ezer.core.learn.replay.Anchors
import com.shlok.ezer.core.learn.replay.Selector
import com.shlok.ezer.core.run.record.RunEvent
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.core.screen.map.ScreenGraph as OldGraph
import com.shlok.ezer.core.screen.map.ScreenGraphCodec as OldCodec
import com.shlok.ezer.core.screen.map.ScreenMapBuilder as OldBuilder
import com.shlok.ezer.core.screen.map.ScreenMapRender as OldRender
import com.shlok.ezer.core.screen.map.ScreenRecognizer as OldRecognizer

class ScreenMapOldNewTest {
    private val r = Random(3)
    private val words = listOf("Home", "Settings", "OK", "Back", "", "a\"b", "\u00dcber", "List", "Home")

    private fun events(): List<RunEvent> {
        fun place() = Anchors(listOf("a.b", "a.b", "a.b", "c.d", null).random(r), List(r.nextInt(4)) { words.random(r) }.distinct())
        var at = place()
        return List(r.nextInt(12)) { i ->
            val after = if (r.nextInt(4) == 0) at else place()
            RunEvent.ActionTarget(i.toLong(), i, listOf("phone_tap", "phone_back", "phone_scroll").random(r), "{}", if (r.nextInt(3) == 0) null else Selector("button", words.random(r), null, listOf(0, 0, 1, 1), 0), at, after,
                effective = r.nextInt(4) > 0, incomplete = r.nextInt(8) == 0).also { at = if (r.nextInt(5) == 0) place() else after }
        }
    }

    private fun saved(all: Map<String, OldGraph>) = all.mapValues { OldCodec.encode(it.value) }

    @Test fun mapsAreDrawnMergedAndSavedAsBefore() = repeat(20_000) {
        val (first, second) = events() to events()
        val (was, now) = OldBuilder().apply("r", first) to ScreenMapBuilder().apply("r", first)
        assertEquals(saved(was).toString(), now.mapValues { ScreenGraphCodec.encode(it.value) }.toString())
        val (was2, now2) = OldBuilder().apply("s", second) to ScreenMapBuilder().apply("s", second)
        for (app in was.keys) if (app in was2) assertEquals(OldCodec.encode(was.getValue(app).mergedWith(was2.getValue(app))), ScreenGraphCodec.encode(now.getValue(app).mergedWith(now2.getValue(app))))
        for ((app, g) in was) {
            assertEquals("either reads what the other saved", g, OldCodec.decode(ScreenGraphCodec.encode(now.getValue(app)))); assertEquals(now.getValue(app), ScreenGraphCodec.decode(OldCodec.encode(g)))
            val ids = g.nodes.keys + "x"
            for (a in ids) for (b in ids) assertEquals("$g $a $b", g.path(a, b)?.toString(), now.getValue(app).path(a, b)?.toString())
            val texts = List(r.nextInt(4)) { words.random(r) }.toSet()
            assertEquals("$texts ${g.nodes().map { it.anchors.keys to it.id }}", OldRecognizer.identify(texts, g.nodes()).toString(), ScreenRecognizer.identify(texts, now.getValue(app).nodes()).toString())
        }
    }

    @Test fun mapsReadAsBeforeButNameTheAction() = repeat(20_000) {
        val seen = events()
        val (was, now) = OldBuilder().apply("r", seen) to ScreenMapBuilder().apply("r", seen)
        for ((app, g) in was) for (id in g.nodes.keys + null) {
            val n = now.getValue(app); val (max, chars) = r.nextInt(1, 6) to listOf(1200, 1200, 60).random(r)
            assertEquals(OldRender.renderPosition(g, id), ScreenMapRender.renderPosition(n, id))
            val allTaps = n.nodes[id]?.transitions.orEmpty().values.all { it.action == "phone_tap" && it.target != null }
            if (allTaps) assertEquals("$g", OldRender.renderMap(g, id, max, chars), ScreenMapRender.renderMap(n, id, max, chars))
            val texts = if (r.nextInt(6) == 0) null else List(r.nextInt(4)) { words.random(r) }.toSet()
            assertEquals(OldRender.renderMapFor(g, texts)?.substringBefore("From this")?.trimEnd(), ScreenMapRender.renderMapFor(n, texts)?.substringBefore("From this")?.trimEnd())
        }
    }

    @Test fun aWayIsCalledWhatItIs() {
        val home = ScreenNode("h", "x", anchors = mapOf("Home" to 1), transitions = listOf(
            Transition("phone_tap", "Settings", TransitionEffect.NAVIGATED, "s"), Transition("phone_back", null, TransitionEffect.NAVIGATED, "s"), Transition("phone_scroll", "List", TransitionEffect.NAVIGATED, "s"), Transition("phone_tap", "Old", TransitionEffect.NAVIGATED, "unknown"),
        ).associateBy { it.key() })
        val text = ScreenMapRender.renderMap(ScreenGraph("x", mapOf("h" to home, "s" to ScreenNode("s", "x", anchors = mapOf("Settings page" to 1)))), "h")
        assertTrue(text, text.endsWith("From this screen you can go:\n  tap \"Settings\" \u2192 Settings page\n  back \u2192 Settings page\n  scroll \"List\" \u2192 Settings page"))
    }

    @Test fun aMapGrowsAndKeepsWhatItKnew() {
        val files = HashMap<String, ScreenGraph>()
        val store = object : ScreenMapStore {
            override fun load(app: String) = files[app]
            override fun save(app: String, graph: ScreenGraph) { files[app] = graph }
            override fun apps() = files.keys.toList()
        }
        fun graph(vararg n: ScreenNode) = ScreenGraph("x", n.associateBy { it.id })
        ScreenMapGrower.grow(store, mapOf("x" to graph(ScreenNode("a", "x", anchors = mapOf("A" to 1))), "empty" to ScreenGraph("empty", emptyMap())))
        ScreenMapGrower.grow(store, mapOf("x" to graph(ScreenNode("a", "x", anchors = mapOf("A" to 1, "N" to 1)), ScreenNode("b", "x"))))
        assertEquals(setOf("x"), files.keys)
        assertEquals(mapOf("A" to 2, "N" to 1), files.getValue("x").nodes.getValue("a").anchors); assertEquals("confirmed" to "provisional", files.getValue("x").nodes.let { it.getValue("a").status to it.getValue("b").status })
    }
}
