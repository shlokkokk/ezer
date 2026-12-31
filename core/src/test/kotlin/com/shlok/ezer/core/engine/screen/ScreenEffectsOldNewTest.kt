package com.shlok.ezer.core.engine.screen

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.WebInfo
import com.shlok.ezer.core.tool.Verb
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test
import com.shlok.ezer.core.screen.uistate.ActionEffect as OldEffect
import com.shlok.ezer.core.screen.uistate.EffectFeedback as OldFeedback
import com.shlok.ezer.core.screen.uistate.InterfaceDiff as OldDiff
import com.shlok.ezer.core.screen.uistate.PortFacts as OldFacts
import com.shlok.ezer.core.screen.uistate.ScreenDiagnosis as OldDiagnosis
import com.shlok.ezer.core.screen.uistate.ScreenFacts as OldScreenFacts
import com.shlok.ezer.core.screen.uistate.TreeQuality as OldQuality
import com.shlok.ezer.core.screen.visual.FrameChange as OldChange
import com.shlok.ezer.core.screen.visual.FrameDiff as OldFrames
import com.shlok.ezer.core.screen.visual.FrameGrid as OldGrid

class ScreenEffectsOldNewTest {
    private val r = Random(12)
    private val made = MadeUpScreens(r)

    @Test fun picturesAreComparedAsBefore() {
        repeat(4_000) {
            val (w, h) = listOf(1080 to 2400, 24 to 48, 24 to 96, 720 to 1296).random(r)
            val base = r.nextInt(); val by = List(r.nextInt(4)) { listOf(r.nextInt(w), r.nextInt(h), r.nextInt(w), r.nextInt(h), r.nextInt()) }
            val before = { x: Int, y: Int -> base * (x * 31 + y) }
            val after = { x: Int, y: Int -> by.firstOrNull { x >= it[0] && y >= it[1] && x < it[2] && y < it[3] }?.get(4) ?: before(x, y) }
            val roi = if (r.nextInt(4) == 0) null else List(4) { r.nextInt(-20, 1_100) }.let { listOf(minOf(it[0], it[2]), minOf(it[1], it[3]), maxOf(it[0], it[2]), maxOf(it[1], it[3])) }
            assertEquals("$roi", OldFrames.compare(OldGrid.sample(w, h, before), OldGrid.sample(w, h, after), roi).toString(), FrameDiff.compare(FrameGrid.sample(w, h, before), FrameGrid.sample(w, h, after), roi).toString())
        }
    }

    @Test fun theEdgeOfThePictureCountsToo() {
        fun differ(sample: (Int, Int, (Int, Int) -> Int) -> Any?) = sample(1080, 2340) { _, _ -> 0 } to sample(1080, 2340) { _, y -> if (y > 2310) -1 else 0 }
        assertEquals("the old one never looked at the last rows", 0.0, differ(OldGrid::sample).let { (a, b) -> OldFrames.compare(a as OldGrid, b as OldGrid) }!!.whole, 0.0)
        assertEquals(1.0 / 48, differ(FrameGrid::sample).let { (a, b) -> FrameDiff.compare(a as FrameGrid, b as FrameGrid) }!!.whole, 0.0)
    }

    @Test fun screensThatLeadNowhereAreExplainedAsBefore() {
        val texts = listOf("Security check", "Slide to verify", "PAY NOW", "Payment PIN", "Enter OTP", "Get code", "Settings", "", "verify you are\nhuman", "Enter", "UPI PIN", "Enter UPI PIN", "Phone")
        repeat(60_000) {
            val any = r.nextBoolean(); val list = List(r.nextInt(4)) { texts.random(r) }; val black = List(r.nextInt(4)) { r.nextInt(4) > 0 }; val apps = listOf(null, "a.b", "c.d")
            val (a, b) = apps.random(r) to apps.random(r); val (window, changing) = r.nextBoolean() to r.nextBoolean(); val n = r.nextInt(3); val password = r.nextInt(4) == 0
            assertEquals(OldDiagnosis.classify(OldScreenFacts(a, window, n, changing, black, list, password, any, b)).toString(), ScreenDiagnosis.classify(ScreenFacts(a, window, n, changing, black, list, password, any, b)).toString())
            assertEquals(OldDiagnosis.paymentText(list), ScreenDiagnosis.paymentText(list))
        }
    }

    private fun short(s: ScreenSnapshot?) = s?.run { "$packageName ${web?.url} $changedDuringRead " + elements.joinToString("\n  ", "\n  ") { "${it.role}|${it.name}|${it.resourceId}|${it.bounds}|${it.centerX},${it.centerY} ${if (it.editable) "E" else ""}${if (it.focused) "F" else ""}${if (it.hint) "H" else ""}${if (it.secret) "S" else ""} ${it.states}" } }

    private fun pair(): Pair<ScreenSnapshot, ScreenSnapshot> {
        val s = made.screen(false).let { a -> a.copy(elements = a.elements.map { if (r.nextInt(12) == 0) it.copy(name = it.name + "long ".repeat(50)) else it }) }.let { a -> if (r.nextBoolean()) a else a.copy(elements = a.elements.take(r.nextInt(4))) }
        fun shifted(a: ScreenSnapshot) = a.copy(elements = a.elements.map { e -> r.nextInt(-150, 150).let { d -> if (e.bounds.size == 4 && r.nextInt(5) == 0) e.copy(bounds = e.bounds.map { it + d }) else e } })
        val later = shifted(if (r.nextInt(5) == 0) s else made.later(s))
        fun web(a: ScreenSnapshot) = a.copy(web = WebInfo(listOf("https://a.b/x", "https://a.b/x#y", "https://a.b/x?q", "https://www.c.d:8/z", "about:blank", "").random(r), listOf("T", "").random(r), listOf("1", "1", "1", "2").random(r), 200))
        return when (r.nextInt(5)) { 0 -> web(s) to web(later); 1 -> s to web(later); 2 -> web(s) to later; else -> s to later }
    }

    @Test fun differencesAreCountedAsBefore() = repeat(200_000) { val (a, b) = pair(); val (was, now) = OldDiff.between(a, b) to InterfaceDiff.between(a, b)
        assertEquals("${short(a)}\n->${short(b)}\n", "$was ${was.none} ${was.major} ${was.changes}", "$now ${now.none} ${now.major} ${now.changes}")
    }

    @Test fun effectsAreJudgedAsBefore() {
        val verbs = listOf(Verb.Tap, Verb.TypeText, Verb.TypeText, Verb.ClearText, Verb.Scroll, Verb.Swipe, Verb.Back, Verb.PhoneGesture, Verb.LaunchApp, Verb.PressKey)
        repeat(200_000) {
            val (a, b) = pair(); val before = a.takeIf { r.nextInt(8) > 0 }; val after = b.takeIf { r.nextInt(12) > 0 }
            val verb = verbs.random(r); val target = a.elements.filter { it.editable || r.nextInt(3) == 0 }.randomOrNull(r)
            val f = PortFacts(listOf(null, null, true, false).random(r), listOf(null, null, null, "s.w").random(r), r.nextInt(6) == 0, r.nextInt(8) == 0, if (r.nextInt(12) == 0) "u.s" else null)
            val frame = if (r.nextBoolean()) null else FrameChange(listOf(0.0, 0.02, 0.6, r.nextDouble()).random(r), listOf(null, 0.0, 0.5, r.nextDouble()).random(r))
            val typed = listOf(null, "Send", "S end", "3", "", "send").random(r); val (enter, secret) = (r.nextInt(5) == 0) to (r.nextInt(6) == 0)
            val was = OldEffect.classify(verb, before, after, OldFacts(f.changed, f.switchedTo, f.verified, f.loading, f.onUserScreen), frame?.let { OldChange(it.whole, it.region) }, target, typed, enter, secret)
            val now = ActionEffect.classify(verb, before, after, f, frame, target, typed, enter, secret)
            val case = "$verb $f $frame typed=[$typed] enter=$enter secret=$secret target=${target?.resourceId}|${target?.name}|${target?.bounds}\n${short(before)}\n->${short(after)}\n"
            assertEquals(case, "$was", "$now"); assertEquals(case, was?.toJson()?.toString(), now?.toJson()?.toString())
            if (was != null && now != null) for (blind in listOf(true, false)) for (told in listOf(true, false))
                assertEquals(case, OldFeedback.hint(was.copy(treeBlind = blind), verb, told), EffectFeedback.hint(now.copy(treeBlind = blind), verb, told))
        }
    }

    @Test fun whatTheElementsCannotShowIsKnownAsBefore() = repeat(4_000) {
        val s = made.screen(false).takeIf { r.nextInt(9) > 0 }; val target: UiElement? = s?.elements?.randomOrNull(r)?.takeIf { r.nextInt(3) == 0 }
        val region = listOf(null, List(4) { r.nextInt(999) }.let { listOf(minOf(it[0], it[2]), minOf(it[1], it[3]), maxOf(it[0], it[2]), maxOf(it[1], it[3])) }, listOf(r.nextInt(500), r.nextInt(500)).let { it + it.map { v -> v + 60 } }, listOf(1)).random(r)
        for (verb in Verb.entries) for (q in listOf(null) + TreeQuality.entries)
            assertEquals("$verb $q $region ${target?.bounds} ${short(s)}", OldEffect.treeBlind(verb, q?.let { OldQuality.valueOf(it.name) }, s, target, region), ActionEffect.treeBlind(verb, q, s, target, region))
    }
}
