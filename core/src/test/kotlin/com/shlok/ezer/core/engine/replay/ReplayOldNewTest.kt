package com.shlok.ezer.core.engine.replay

import com.shlok.ezer.core.learn.replay.Anchors as OldAnchors
import com.shlok.ezer.core.learn.replay.Route as OldRoute
import com.shlok.ezer.core.learn.replay.RouteAnchors as OldRouteAnchors
import com.shlok.ezer.core.learn.replay.RouteCodec as OldRouteCodec
import com.shlok.ezer.core.learn.replay.RouteMatcher as OldRouteMatcher
import com.shlok.ezer.core.learn.replay.RouteSlots as OldRouteSlots
import com.shlok.ezer.core.learn.replay.RouteStep as OldRouteStep
import com.shlok.ezer.core.learn.replay.Selector as OldSelector
import com.shlok.ezer.core.learn.replay.effectiveWrite as oldEffectiveWrite
import com.shlok.ezer.core.learn.replay.replacing as oldReplacing
import com.shlok.ezer.core.learn.replay.restored as oldRestored
import com.shlok.ezer.core.learn.replay.samePath as oldSamePath
import com.shlok.ezer.core.learn.replay.sameTemplate as oldSameTemplate
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class ReplayOldNewTest {
    private val names = listOf("Settings", "Save", "Home", "Total $10", "50%", "   ", "a".repeat(30), "Next")
    private val roles = listOf("button", "text", "list", "grid", "edit")
    private val verbs = listOf(Verb.Tap, Verb.TypeText, Verb.LaunchApp, Verb.OpenLink, Verb.Scroll, null)

    @Test
    fun randomizedOldNewParity() {
        val rng = Random(42L)

        repeat(2_200) { iter ->
            // 1. RouteAnchors.stable
            val text = names[rng.nextInt(names.size)]
            assertEquals("stable@$iter", OldRouteAnchors.stable(text), RouteAnchors.stable(text))

            // 2. effectiveWrite
            val verb = verbs[rng.nextInt(verbs.size)]
            val result = buildJsonObject {
                put("ok", JsonPrimitive(rng.nextBoolean()))
                when (rng.nextInt(3)) {
                    0 -> put("changed", JsonPrimitive(true))
                    1 -> put("changed", JsonPrimitive(false))
                    else -> Unit
                }
                if (rng.nextBoolean()) put("verification", JsonPrimitive("match"))
            }
            assertEquals("effectiveWrite@$iter", oldEffectiveWrite(verb, result), effectiveWrite(verb, result))

            // 3. ScreenSnapshot helpers
            val count = rng.nextInt(1, 5)
            val elements = (0 until count).map { idx ->
                val x1 = rng.nextInt(0, 80)
                val y1 = rng.nextInt(0, 80)
                val x2 = x1 + rng.nextInt(1, 40)
                val y2 = y1 + rng.nextInt(1, 40)
                UiElement(
                    ref = "e$idx",
                    role = roles[rng.nextInt(roles.size)],
                    name = names[rng.nextInt(names.size)],
                    centerX = (x1 + x2) / 2,
                    centerY = (y1 + y2) / 2,
                    bounds = listOf(x1, y1, x2, y2),
                    resourceId = if (rng.nextBoolean()) "id/item$idx" else null,
                    clickable = rng.nextBoolean(),
                    editable = rng.nextInt(5) == 0,
                    scrollable = rng.nextInt(6) == 0,
                    hint = rng.nextBoolean(),
                )
            }
            val snap = ScreenSnapshot("s$iter", "com.example.app", elements, 120, 120)
            assertEquals("texts@$iter", OldRouteAnchors.texts(snap), RouteAnchors.texts(snap))

            val picked = elements.first()
            assertEquals("storedName@$iter", OldRouteAnchors.storedName(picked), RouteAnchors.storedName(picked))

            val oldSel = OldRouteAnchors.selector(snap, picked)
            val newSel = RouteAnchors.selector(snap, picked)
            assertEquals("selector.role@$iter", oldSel.role, newSel.role)
            assertEquals("selector.name@$iter", oldSel.name, newSel.name)
            assertEquals("selector.resourceId@$iter", oldSel.resourceId, newSel.resourceId)
            assertEquals("selector.ordinal@$iter", oldSel.ordinal, newSel.ordinal)

            val qx = rng.nextInt(0, 120)
            val qy = rng.nextInt(0, 120)
            assertEquals("elementAt@$iter", OldRouteAnchors.elementAt(snap, qx, qy)?.ref, RouteAnchors.elementAt(snap, qx, qy)?.ref)

            // 4. RouteMatcher bigrams / jaccard / validated / parse
            val s1 = "Open ${names[rng.nextInt(names.size)]} page"
            val s2 = "Open ${names[rng.nextInt(names.size)]} screen"
            val ob1 = OldRouteMatcher.bigrams(s1)
            val nb1 = RouteMatcher.bigrams(s1)
            assertEquals("bigrams@$iter", ob1, nb1)
            val ob2 = OldRouteMatcher.bigrams(s2)
            assertEquals("jaccard@$iter", OldRouteMatcher.jaccard(ob1, ob2), RouteMatcher.jaccard(nb1, RouteMatcher.bigrams(s2)), 1e-12)

            // 5. RouteSlots + RouteCodec + RouteStore helpers
            val oldStep = OldRouteStep("tap", "{}", oldSel, OldAnchors("com.example.app", listOf("Home")), OldAnchors("com.example.app", listOf("Next")))
            val newStep = RouteStep("tap", "{}", newSel, Anchors("com.example.app", listOf("Home")), Anchors("com.example.app", listOf("Next")))
            val slotCount = rng.nextInt(0, 3)
            val template = when (slotCount) {
                0 -> "Open settings"
                1 -> "Search {1} in notes"
                else -> "Send {1} to {2}"
            }
            val said = when (slotCount) {
                0 -> "Open settings"
                1 -> "Search apples in notes"
                else -> "Send hello to alice"
            }
            val oldRoute = OldRoute("id$iter", template, slotCount, listOf("com.example.app"), emptyMap(), listOf(oldStep), lastUsedMs = iter.toLong())
            val newRoute = Route("id$iter", template, slotCount, listOf("com.example.app"), emptyMap(), listOf(newStep), lastUsedMs = iter.toLong())

            assertEquals("slots@$iter", OldRouteSlots.extract(oldRoute, said), RouteSlots.extract(newRoute, said))
            assertEquals("codec.old@$iter", oldRoute.id, OldRouteCodec.decode(OldRouteCodec.encode(oldRoute)).id)
            assertEquals("codec.new@$iter", newRoute.id, RouteCodec.decode(RouteCodec.encode(newRoute)).id)
            assertEquals("sameTemplate@$iter", oldSameTemplate(oldRoute, oldRoute), sameTemplate(newRoute, newRoute))
            assertEquals("samePath@$iter", oldSamePath(oldRoute, oldRoute), samePath(newRoute, newRoute))
            assertEquals("restored@$iter", with(oldRoute.copy(disabled = true)) { oldRestored() }.disabled, with(newRoute.copy(disabled = true)) { restored() }.disabled)
            assertEquals("replacing@$iter", oldReplacing(oldRoute, listOf(oldRoute.copy(successes = 3))).successes, replacing(newRoute, listOf(newRoute.copy(successes = 3))).successes)
        }
    }
}
