package com.shlok.ezer.core.engine.replay

import com.shlok.ezer.core.engine.screen.session.interfaces
import com.shlok.ezer.core.assembly.toolDispatcher as formerDispatcher
import com.shlok.ezer.core.action.ActionExecutor as FormerExecutor
import com.shlok.ezer.core.action.ActionRecorder as FormerRecorder
import com.shlok.ezer.core.action.Origin as FormerOrigin
import com.shlok.ezer.core.engine.action.ActionExecutor
import com.shlok.ezer.core.engine.action.ActionRecorder
import com.shlok.ezer.core.engine.action.Origin
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.core.engine.phone.PretendPhone
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.engine.safety.guard.OperationGuards
import com.shlok.ezer.core.learn.replay.Route
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.safety.gate.ScreenRecoveryRequired
import com.shlok.ezer.core.safety.gate.TargetAppRestoreFailed
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.Verification
import com.shlok.ezer.core.tool.ToolIndex
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TreeMap
import kotlin.random.Random
import com.shlok.ezer.core.learn.replay.Replayer as FormerReplayer
import com.shlok.ezer.core.learn.replay.RouteAnchors as FormerAnchors
import com.shlok.ezer.core.learn.replay.RouteChoice as FormerChoice
import com.shlok.ezer.core.learn.replay.RouteRecorder as FormerRouteRecorder
import com.shlok.ezer.core.learn.replay.RouteSlots as FormerSlots

/** Tasks on a made-up phone are recorded as ways by the recorder before and by this one, and both go them again: on the same phone, on another one, and with things in between. */
@OptIn(ExperimentalCoroutinesApi::class)
class RouteLifeOldNewTest {
    private class Log : RunSink {
        val events = mutableListOf<RunEvent>()
        override fun event(e: RunEvent) { events += e }
        override fun media(mediaId: Int, png: ByteArray) = Unit
    }

    /** Here a field shows what was typed, mostly. */
    private class Phone(seed: Int, calm: Boolean, val made: PretendPhone = PretendPhone(seed, calm)) : ScreenPort by made {
        private val luck = Random(seed)
        override suspend fun typeText(ref: String?, snapshotId: String?, text: String): ActionResult = when (val done = made.typeText(ref, snapshotId, text)) {
            is ActionResult.Ok -> done.copy(verification = if (luck.nextInt(8) == 0) Verification.UNKNOWN else Verification.MATCH)
            else -> done
        }
    }

    /** What was done, and with which words the user asked for it. */
    private class Told(val goal: String, val events: List<RunEvent>, val index: ToolIndex)

    private suspend fun TestScope.task(seed: Int): Told {
        val r = Random(seed)
        val log = Log()
        val tools = toolDispatcher(Phone(seed, calm = r.nextInt(4) > 0)).apply { captureTargets = true }
        val entry = ActionExecutor(tools, OperationGuards(), ConfirmationGate(), gate = {}, recorder = ActionRecorder(log, { currentTime }))
        val typed = mutableListOf<String>()
        var calls = 0
        suspend fun step(name: String, args: String) = entry.run(Part.ToolCall("c${++calls}", name, args), Origin.Model(calls))
        if (r.nextInt(3) > 0) step("phone_launch_app", """{"package":"com.shop"}""")
        repeat(r.nextInt(1, 7)) {
            step("phone_list_elements", "{}")
            val shown = tools.interfaces.recent().lastOrNull()
            val ref = shown?.elements?.filter { it.clickable || it.editable }?.randomOrNull(r)
            val at = """"ref":"${ref?.ref ?: "@e1"}","snapshotId":"${shown?.snapshotId ?: "s1"}""""
            when (r.nextInt(8)) {
                0 -> step("phone_scroll", """{"direction":"${listOf("up", "down").random(r)}"}""")
                1 -> step("phone_back", "{}")
                2 -> step("phone_press_key", """{"key":"KEYCODE_ENTER"}""")
                3 -> step("phone_tap", """{"x":${r.nextInt(1000)},"y":${r.nextInt(1000)}}""")
                4, 5 -> {
                    val field = shown?.elements?.filter { it.editable }?.randomOrNull(r)?.ref
                    val text = TYPED.random(r)
                    typed += text
                    if (field != null) step("phone_type_text", """{"text":"$text","ref":"$field","snapshotId":"${shown.snapshotId}"}""")
                }
                else -> step("phone_tap", "{$at}")
            }
        }
        val parts = typed.map { if (r.nextInt(8) == 0) PageValues.mark(it) else it }.let { if (r.nextInt(5) == 0) it.dropLast(1) else it }
        val goal = "Open the shop" + parts.withIndex().joinToString("") { (i, text) -> " ${LINKS[i % LINKS.size]} $text" } + listOf("", " now", " {1}").random(r).let { if (it == " {1}" && r.nextInt(5) > 0) "" else it }
        val more = when (r.nextInt(30)) {
            0 -> RunEvent.Takeover(1, "login", "done", 1, 0)
            1 -> RunEvent.State(1, "waiting_input", "")
            2 -> RunEvent.ToolResult(1, 1, "ask_user", "{}", null, null, 1)
            else -> null
        }
        return Told(goal, log.events + listOfNotNull(more) + RunEvent.TaskEnded(9, if (r.nextInt(20) == 0) "failed" else "succeeded", "Done"), tools.index)
    }

    private fun gate(seed: Int): suspend () -> Unit {
        val luck = Random(seed)
        return { when (luck.nextInt(60)) { 0 -> throw ScreenRecoveryRequired(); 1 -> throw TargetAppRestoreFailed("com.shop", "It was closed") } }
    }

    private suspend fun TestScope.again(route: Route, values: List<String>, phone: Int, calm: Boolean, new: Boolean): String {
        val log = Log()
        val start = currentTime
        val clock = { currentTime - start }
        val on = Phone(phone, calm)
        val end = if (new) {
            val tools = toolDispatcher(on)
            val entry = ActionExecutor(tools, OperationGuards(), ConfirmationGate(), gate = {}, recorder = ActionRecorder(log, clock))
            Replayer(tools, entry, gate(phone), log, clock).run(RouteChoice(route, values))
        } else {
            val tools = formerDispatcher(on)
            val entry = FormerExecutor(tools, OperationGuards(), ConfirmationGate(), gate = {}, recorder = FormerRecorder(log, clock))
            FormerReplayer(tools, entry, gate(phone), log, clock).run(FormerChoice(route, values))
        }
        return (log.events.map { "$it".replace(TIMES, "") } + on.made.calls + "$end").joinToString("\n")
    }

    @Test fun `a way is recorded, read and gone as before`() = runTest {
        val seen = TreeMap<String, Int>()
        fun count(what: String) = seen.merge(what, 1, Int::plus)
        val wrong = mutableListOf<String>()
        for (seed in 1..SEEDS) {
            val told = task(seed)
            val new = RouteRecorder.record(told.goal, told.events, 5, told.index)
            val old = FormerRouteRecorder.record(told.goal, told.events, 5, told.index)
            // A place to fill in that the user wrote himself was taken for one.
            if (Regex("""\{\d+\}""").containsMatchIn(told.goal)) { assertEquals(null, new); count("own braces"); continue }
            if (new?.copy(id = "") != old?.copy(id = "")) { wrong += "#$seed ${told.goal}\n  before $old\n  now    $new"; continue }
            if (new == null) { count("none"); continue }
            count("way with ${new.slots}")
            val said = listOf(told.goal, told.goal.replace(TYPED[0], "a coat"), told.goal + " ", told.goal.replace("shop", "Shop")).random(Random(seed))
            val values = Slots.read(new, said)
            val before = FormerSlots.extract(new, said)
            if (values != before) { wrong += "#$seed read $said from ${new.template}\n  before $before\n  now    $values"; continue }
            count(if (values == null) "not read" else "read")
            val phone = if (seed % 4 == 0) seed + 1 else seed
            val calm = seed % 5 > 0
            val was = again(new, values ?: List(new.slots) { "x$it" }, phone, calm, new = false)
            val now = again(new, values ?: List(new.slots) { "x$it" }, phone, calm, new = true)
            now.substring(maxOf(now.lastIndexOf("\nDiverged("), now.lastIndexOf("\nCompleted("), now.lastIndexOf("\nStopped")) + 1).let { end -> count(if (end.startsWith("Diverged")) Regex("\\([a-z][^()]*\\), seen").find(end)?.value?.take(45) ?: "?" else end.substringBefore("(")) }
            if (was != now) wrong += "#$seed ${new.template}\n" + was.lines().zip(now.lines()).firstOrNull { (a, b) -> a != b }.let { "  before ${it?.first?.take(400)}\n  now    ${it?.second?.take(400)}" }
        }
        println("SEEN $seen")
        assertEquals("${wrong.size} of $SEEDS\n" + wrong.take(8).joinToString("\n"), 0, wrong.size)
        assertTrue("$seen", (seen["Completed"] ?: 0) > SEEDS / 20)
    }

    @Test fun `pages and elements are recognized by the same words`() = runTest {
        for (seed in 1..SEEDS) {
            val phone = PretendPhone(seed)
            val (a, b) = phone.snapshot() to phone.also { it.scroll(null, null, true) }.snapshot()
            val r = Random(seed)
            assertEquals(FormerAnchors.texts(a), Landmarks.of(a))
            assertEquals(FormerAnchors.after(a, b), Landmarks.after(a, b))
            for (e in a.elements) {
                assertEquals(FormerAnchors.selector(a, e), Landmarks.selector(a, e))
                assertEquals(FormerAnchors.before(a, e), Landmarks.before(a, e))
            }
            repeat(20) { val (x, y) = r.nextInt(1000) to r.nextInt(1000); assertEquals(FormerAnchors.elementAt(a, x, y), Landmarks.at(a, x, y)) }
        }
    }

    @Test fun `the values are read out of any wording as before`() {
        val seen = TreeMap<String, Int>()
        repeat(20_000) { seed ->
            val r = Random(seed)
            val words = listOf("Send", "to", "saying", "and", "a", "aa", " ", "\n", "x", "then")
            fun text() = List(r.nextInt(1, 6)) { words.random(r) }.joinToString(listOf(" ", "").random(r))
            val slots = r.nextInt(4)
            val order = (1..slots).shuffled(r)
            val template = text() + order.joinToString("") { " {$it} ${text()}" }.let { if (r.nextInt(3) == 0) it.trimEnd() else it }
            val route = Route("r", template, if (r.nextInt(20) == 0) slots + 1 else slots, emptyList(), emptyMap(), emptyList(), lastUsedMs = 0)
            val said = order.fold(template) { t, n -> t.replace("{$n}", listOf("Sam", "hello world", "a", "aa then a", " b ").random(r)) }.let { if (r.nextInt(10) == 0) "$it x" else it }
            val now = Slots.read(route, said)
            assertEquals("$template | $said", FormerSlots.extract(route, said), now)
            seen.merge(if (now == null) "null" else "${now.size}", 1, Int::plus)
        }
        assertTrue("$seen", seen.getValue("3") > 500 && seen.getValue("null") > 500)
    }

    @Test fun `a number too big to be a place is just text`() {
        val route = Route("r", "Write {99999999999} to {1}", 1, emptyList(), emptyMap(), emptyList(), lastUsedMs = 0)
        assertEquals(listOf("Sam"), Slots.read(route, "Write {99999999999} to Sam"))
        assertEquals("{99999999999} Sam", Slots.fill("{99999999999} {1}", listOf("Sam")))
        assertEquals(null, Slots.fill("{2}", listOf("Sam")))
    }

    private companion object {
        const val SEEDS = 400
        val TYPED = listOf("red shoes", "Hello", "size 42", "Sam Lee", "a", "line")
        val LINKS = listOf("and write", "then add", "with")
        val TIMES = Regex("""\b(atMs|durationMs|waitMs)=\d+(, )?|, timing=(null|StepTiming\(.*?\))""")
    }
}
