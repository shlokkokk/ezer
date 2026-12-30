package com.shlok.ezer.core.engine.run

import com.shlok.ezer.core.run.Channel
import com.shlok.ezer.core.run.ChannelInput
import com.shlok.ezer.core.run.ChannelInputSink
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.core.run.MemoryOutboxStore
import com.shlok.ezer.core.run.MemoryOwnerIdentity
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunInput
import com.shlok.ezer.core.run.SendOutcome
import com.shlok.ezer.core.action.ConfirmChoice
import com.shlok.ezer.core.tool.HandBack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random
import com.shlok.ezer.core.run.ChannelCommands as OldCommands
import com.shlok.ezer.core.run.ChannelGateway as OldGateway
import com.shlok.ezer.core.run.ChannelMarkup as OldMarkup
import com.shlok.ezer.core.run.ChannelPairing as OldPairing
import com.shlok.ezer.core.run.ChannelText as OldText
import com.shlok.ezer.core.run.ManualControl as OldControl
import com.shlok.ezer.core.run.Outbox as OldOutbox
import com.shlok.ezer.core.run.RunInbox as OldInbox

/** The parts around a run beside those of before: the same made-up day on both sides, and the same told by both. */
@OptIn(ExperimentalCoroutinesApi::class)
class RunPartsOldNewTest {
    private fun <T> Random.of(list: List<T>) = list[nextInt(list.size)]
    private fun Random.text(parts: List<String>, most: Int) = (0..nextInt(most)).joinToString("") { of(parts) }

    @Test fun pairingWords() {
        val r = Random(1)
        val parts = listOf("!pair", "/pair", "PAIR", "pair", " ", "  ", "\n", "ABC234", "abc234", "/start", "/start@bot", "/START", "x", "@", "")
        repeat(20_000) {
            val t = r.text(parts, 5); val code = r.of(listOf("ABC234", " abc234 ", "", " "))
            assertEquals(t, OldPairing.isPairingCommand(t), ChannelPairing.isPairingCommand(t))
            assertEquals(t, OldPairing.parse(t), ChannelPairing.parse(t))
            assertEquals(t, OldPairing.matches(t, code), ChannelPairing.matches(t, code))
            assertEquals(t, OldPairing.startPayload(t), ChannelPairing.startPayload(t))
            // A bare "/start@bot", as groups send it, used to become a task.
            if (OldPairing.isStartCommand(t)) assertTrue(t, ChannelPairing.isStartCommand(t))
            assertEquals(t, OldCommands.isStop(t), ChannelCommands.isStop(t))
        }
        assertTrue(ChannelPairing.isStartCommand("/start@ezer_bot"))
        for (t in listOf("stop", " STOP ALL ", "/cancel", "Cancel task", "stop it", "1", " ١", "۱", "11", "", "yes")) {
            assertEquals(t, OldCommands.isStop(t), ChannelCommands.isStop(t)); assertEquals(t, OldCommands.isApproval(t), ChannelCommands.isApproval(t))
        }
        assertEquals(OldPairing.generate(9, Random(5)), ChannelPairing.generate(9, Random(5)))
    }

    private val marks = listOf("**", "*", "_", "__", "~~", "`", "```", "\n", "\n\n", "\n```kt\n", "\n```\n", "# ", "### ", "> ", "- ", "  * ", "1. ", "---\n", "[", "](", ")", "https://a.b/c?d=1&e=2",
        "[site](https://a.b/c)", "![p](x.png)", " ", "  ", "word", "two words", "End. Next", "3.5", "…", "?", "<b>", "&", "é", "😀", "|", "a", "\t", "\r\n", ";")

    @Test fun textForEveryService() {
        val r = Random(2); var changed = 0
        repeat(60_000) { n ->
            val t = r.text(marks, 14)
            for (m in ChannelMarkup.entries) {
                val old = OldText.format(t, OldMarkup.valueOf(m.name)); val new = ChannelText.format(t, m)
                if (old != t) changed++
                // A strong heading had two marks around it, and an address was cut at its first bracket.
                val known = Regex("(?m)^#{1,6}[ \\t].*(\\*\\*|__)").containsMatchIn(t) || Regex("]\\([^)\\s]*\\(").containsMatchIn(t)
                if (!known) assertEquals("$n $m <$t>", old, new)
            }
            val size = 2 + r.nextInt(60); val indent = r.nextBoolean()
            assertEquals("<$t> $size", OldText.split(t, size, indent), ChannelText.split(t, size, indent))
        }
        assertTrue(changed > 20_000)
    }

    @Test fun whatIsBetterInTexts() {
        assertEquals("*Plan*\nText", ChannelText.format("## **Plan**\nText", ChannelMarkup.SlackMrkdwn))
        assertEquals("<https://en.wikipedia.org/wiki/Mercury_(planet)|Mercury>.", ChannelText.format("[Mercury](https://en.wikipedia.org/wiki/Mercury_(planet)).", ChannelMarkup.SlackMrkdwn))
        assertEquals("(see a (https://x.y))", ChannelText.format("(see [a](https://x.y))", ChannelMarkup.Plain))
        assertEquals("7 up", ChannelText.format("\u00007\u0000 up", ChannelMarkup.Plain))
    }

    private val peers = listOf(ChannelPeer("tg", "me", "t1"), ChannelPeer("tg", "me", "t2"), ChannelPeer("tg", "other", "t1"), ChannelPeer("ds", "me", "t1"))

    @Test fun whatAMessageIs() = runTest {
        repeat(20_000) { seed ->
            val told = listOf(false, true).map { new ->
                val r = Random(seed); val log = mutableListOf<String>()
                val ask = if (r.nextInt(4) == 0) null else Delivery.Ask("d", "t1", r.of(listOf("a1", "a2")), r.of(Delivery.Ask.Kind.entries), "?")
                val takes = r.nextInt(3) > 0; val late = r.nextBoolean(); val buttons = r.nextInt(4) > 0
                var sink: ChannelInputSink? = null
                val channel = object : Channel {
                    override val id = "tg"; override val confirms = buttons
                    override fun start(sink_: ChannelInputSink): AutoCloseable { sink = sink_; return AutoCloseable { } }
                    override fun acknowledge(messageId: String) { log += "seen $messageId" }
                    override suspend fun send(peer: ChannelPeer, delivery: Delivery) = SendOutcome.Delivered
                }
                val owners = MemoryOwnerIdentity().also { it.bind(peers[0]); it.bind(peers[3]) }
                val active: (String) -> Delivery.Ask? = { thread -> ask.takeIf { thread == "t1" } }
                if (new) ChannelGateway(owners, active, object : ChannelGateway.Route {
                    override suspend fun newTask(peer: ChannelPeer, messageId: String, text: String) { log += "task $peer $messageId $text" }
                    override suspend fun answer(threadId: String, askId: String, text: String) = takes.also { log += "answer $threadId $askId $text" }
                    override suspend fun confirm(threadId: String, askId: String, choice: ConfirmChoice) = takes.also { log += "confirm $threadId $askId $choice" }
                    override suspend fun stop(runId: RunId) { log += "stop $runId" }
                    override suspend fun cancelAsk(threadId: String) { log += "drop $threadId" }
                    override suspend fun answersLate(peer: ChannelPeer, messageId: String, text: String) = late.also { log += "late $messageId" }
                    override suspend fun askClosed(peer: ChannelPeer, messageId: String) { log += "closed $messageId" }
                }).start(channel) else OldGateway(owners, active, object : OldGateway.Route {
                    override suspend fun newTask(peer: ChannelPeer, messageId: String, text: String) { log += "task $peer $messageId $text" }
                    override suspend fun answer(threadId: String, askId: String, text: String) = takes.also { log += "answer $threadId $askId $text" }
                    override suspend fun confirm(threadId: String, askId: String, choice: ConfirmChoice) = takes.also { log += "confirm $threadId $askId $choice" }
                    override suspend fun stop(runId: RunId) { log += "stop $runId" }
                    override suspend fun cancelAsk(threadId: String) { log += "drop $threadId" }
                    override suspend fun answersLate(peer: ChannelPeer, messageId: String, text: String) = late.also { log += "late $messageId" }
                    override suspend fun askClosed(peer: ChannelPeer, messageId: String) { log += "closed $messageId" }
                }).start(channel)
                val peer = if (r.nextInt(5) == 0) r.of(peers) else peers[0]
                sink!!.receive(when (r.nextInt(6)) {
                    0 -> ChannelInput.Stop(peer, RunId("r"))
                    1 -> ChannelInput.Confirm(peer, r.of(listOf("a1", "a2")), r.of(ConfirmChoice.entries))
                    else -> ChannelInput.Text(peer, "m", r.of(listOf("1", "stop", "yes", "Buy milk", " ١ ")), r.of(listOf(null, null, "a1", "a2")), r.nextBoolean())
                })
                log.toString()
            }
            assertEquals("$seed", told[0], told[1])
        }
    }

    private interface Post { suspend fun prepare(p: ChannelPeer, d: List<Delivery>); suspend fun deliver(c: Channel, p: ChannelPeer, d: Delivery): Any; fun uncertain(): Any }

    @Test fun aMessageGoesOutAtMostOnce() = runTest {
        val ends = mutableMapOf<String, Int>()
        repeat(3_000) { seed ->
            val told = listOf(false, true).map { new ->
                val r = Random(seed); val log = mutableListOf<String>(); val store = MemoryOutboxStore()
                fun post(): Post = if (new) Outbox(store).let { o -> object : Post {
                    override suspend fun prepare(p: ChannelPeer, d: List<Delivery>) = o.prepare(p, d)
                    override suspend fun deliver(c: Channel, p: ChannelPeer, d: Delivery) = o.deliver(c, p, d)
                    override fun uncertain() = o.uncertain()
                } } else OldOutbox(store).let { o -> object : Post {
                    override suspend fun prepare(p: ChannelPeer, d: List<Delivery>) = o.prepare(p, d)
                    override suspend fun deliver(c: Channel, p: ChannelPeer, d: Delivery) = o.deliver(c, p, d)
                    override fun uncertain() = o.uncertain()
                } }
                var box = post()
                val channel = object : Channel {
                    override val id = "tg"; override val confirms = true
                    override fun isAlive(peer: ChannelPeer) = r.nextInt(6) > 0
                    override fun start(sink: ChannelInputSink) = AutoCloseable { }
                    override suspend fun send(peer: ChannelPeer, delivery: Delivery): SendOutcome {
                        log += "out ${delivery.id}"
                        return when (r.nextInt(6)) { 0 -> SendOutcome.Failed; 1 -> SendOutcome.Uncertain; 2 -> throw CancellationException("off"); 3 -> error("broken"); else -> SendOutcome.Delivered }
                    }
                }
                repeat(12) {
                    fun any(): Delivery = Delivery.Notice("n${r.nextInt(4)}", r.of(listOf("t1", "t1", "t2")), r.of(listOf("a", "a", "a", "b")))
                    val peer = r.of(peers)
                    val did = try {
                        when (r.nextInt(5)) {
                            0 -> box.prepare(peer, List(1 + r.nextInt(3)) { any() })
                            1 -> { box = post(); "restart" }
                            else -> box.deliver(channel, peer, any())
                        }
                    } catch (e: CancellationException) { "cancelled" } catch (e: IllegalArgumentException) { "refused ${e.message}" }
                    ends.merge("$did".substringBefore('(').take(12) + "$did".substringAfterLast("state="), 1, Int::plus)
                    log += "$did"
                }
                log += "${store.all()} ${box.uncertain()}"
                log.joinToString("\n")
            }
            assertEquals("$seed", told[0], told[1])
        }
        assertTrue("$ends", ends.size >= 7)
    }

    /** One slow service held up all the others. */
    @Test fun aSlowServiceHoldsUpNobodyElse() = runTest {
        val box = Outbox()
        fun service(name: String, ms: Long) = object : Channel {
            override val id = name; override val confirms = true
            override fun start(sink: ChannelInputSink) = AutoCloseable { }
            override suspend fun send(peer: ChannelPeer, delivery: Delivery): SendOutcome { delay(ms); return SendOutcome.Delivered }
        }
        val times = mutableListOf<Pair<String, Long>>()
        launch { box.deliver(service("tg", 60_000), peers[0], Delivery.Notice("1", "t1", "x")); times += "slow" to currentTime }
        launch { delay(1); box.deliver(service("tg", 0), peers[1], Delivery.Notice("2", "t2", "x")); times += "behind" to currentTime }
        launch { delay(1); box.deliver(service("ds", 5), peers[3], Delivery.Notice("3", "t1", "x")); times += "other" to currentTime }
        advanceUntilIdle()
        assertEquals(listOf("other" to 6L, "slow" to 60_000L, "behind" to 60_000L), times)
    }

    @Test fun whatTheUserSaysMeanwhile() = runTest {
        repeat(5_000) { seed ->
            val told = listOf(false, true).map { new ->
                val r = Random(seed); val log = mutableListOf<String>()
                val old = OldInbox(); val now = RunInbox()
                repeat(16) {
                    val id = "m${r.nextInt(4)}"; val text = r.of(listOf("hi", "\u2063x")); val ask = r.of(listOf(null, "a")); val yes = r.nextBoolean()
                    val did: Any? = when (r.nextInt(14)) {
                        0 -> if (new) now.cancel() else old.cancel()
                        1, 2 -> if (new) now.steer(id, text) else old.steer(id, text)
                        3 -> if (new) now.steerCurrent(id, text) else old.steerCurrent(id, text)
                        4, 5 -> if (new) now.withdrawSteer(id) else old.withdrawSteer(id)
                        6 -> if (new) now.takeSteers() else old.takeSteers()
                        7 -> if (r.nextInt(3) > 0) null else if (new) now.close() else old.close()
                        8 -> if (r.nextInt(3) > 0) null else if (new) now.closeUnlessSteered() else old.closeUnlessSteered()
                        9 -> if (new) now.nextTaskMessages() else old.nextTaskMessages()
                        10 -> if (r.nextInt(3) > 0) null else if (new) now.handoffUnconsumed() else old.handoffUnconsumed()
                        11 -> if (new) now.bind(object : RunInbox.Handler {
                            override suspend fun answer(text: String, askId: String?) = yes.also { log += "answer <$text> $askId" }
                            override suspend fun confirm(choice: ConfirmChoice, askId: String?) = yes.also { log += "confirm $choice $askId" }
                            override suspend fun handBack(result: HandBack, askId: String?) = yes.also { log += "back $result $askId" }
                            override fun cancel() { log += "cancel" }
                        }) else old.bind(object : OldInbox.Handler {
                            override suspend fun answer(text: String, askId: String?) = yes.also { log += "answer <$text> $askId" }
                            override suspend fun confirm(choice: ConfirmChoice, askId: String?) = yes.also { log += "confirm $choice $askId" }
                            override suspend fun handBack(result: HandBack, askId: String?) = yes.also { log += "back $result $askId" }
                            override fun cancel() { log += "cancel" }
                        })
                        else -> {
                            val input = when (r.nextInt(6)) {
                                0 -> RunInput.Steer(id, text); 1 -> RunInput.Redirect(id, text); 2 -> RunInput.Confirm(r.of(ConfirmChoice.entries), ask)
                                3 -> RunInput.HandBack(HandBack(com.shlok.ezer.core.tool.HandBackOutcome.complete), ask); else -> RunInput.Answer(text, ask)
                            }
                            if (new) now.send(input) else old.send(input)
                        }
                    }
                    val pull = r.nextInt(4) == 0
                    log += "$did ${if (new) now.hasSteers() else old.hasSteers()} ${if (new) now.wasCancelled else old.wasCancelled} ${if (new) now.signal.pending.value else old.signal.pending.value}"
                    if (pull) log += (if (new) now.redirects.tryReceive() else old.redirects.tryReceive()).toString().substringBefore('@')
                }
                log.joinToString("\n")
            }
            assertEquals("$seed", told[0], told[1])
        }
    }

    /** What both controls can do, under one roof. */
    private interface Control {
        val told: String
        fun session(): Any
        fun giveUp(s: Any)
        fun observer(): Any
        suspend fun plan(who: Any, block: suspend () -> Unit)
        suspend fun step(looks: Boolean, refresh: Boolean, fresh: Boolean, o: Any?, block: suspend () -> Unit)
        suspend fun begin(ms: Long, s: Any): Boolean
        suspend fun touch(s: Any?, block: suspend () -> String): String?
        suspend fun resize(block: suspend () -> Boolean): Boolean
        suspend fun end(s: Any?, ok: suspend () -> Boolean)
        suspend fun close()
    }

    private fun control(new: Boolean, lift: suspend () -> Unit): Control = if (new) object : Control {
        val c = ManualControl(lift)
        override val told get() = "${c.state.value} v${c.version} ${c.currentSession != null}"
        override fun session() = ManualControl.Session()
        override fun giveUp(s: Any) = (s as ManualControl.Session).cancel()
        override fun observer() = ManualControl.Observer()
        override suspend fun plan(who: Any, block: suspend () -> Unit) = c.plan(who, block)
        override suspend fun step(looks: Boolean, refresh: Boolean, fresh: Boolean, o: Any?, block: suspend () -> Unit) =
            if (o == null) c.automatic(looks, refresh, { fresh }, block = block) else c.automatic(looks, refresh, { fresh }, o as ManualControl.Observer, block)
        override suspend fun begin(ms: Long, s: Any) = c.begin(ms, s as ManualControl.Session)
        override suspend fun touch(s: Any?, block: suspend () -> String) = c.userInput(s as ManualControl.Session?, block)
        override suspend fun resize(block: suspend () -> Boolean) = c.reconfigure(block)
        override suspend fun end(s: Any?, ok: suspend () -> Boolean) = c.end(s as ManualControl.Session?, ok)
        override suspend fun close() = c.close()
    } else object : Control {
        val c = OldControl(lift)
        override val told get() = "${c.state.value} v${c.version} ${c.currentSession != null}"
        override fun session() = OldControl.Session()
        override fun giveUp(s: Any) = (s as OldControl.Session).cancel()
        override fun observer() = OldControl.Observer()
        override suspend fun plan(who: Any, block: suspend () -> Unit) = c.plan(who, block)
        override suspend fun step(looks: Boolean, refresh: Boolean, fresh: Boolean, o: Any?, block: suspend () -> Unit) =
            if (o == null) c.automatic(looks, refresh, { fresh }, block = block) else c.automatic(looks, refresh, { fresh }, o as OldControl.Observer, block)
        override suspend fun begin(ms: Long, s: Any) = c.begin(ms, s as OldControl.Session)
        override suspend fun touch(s: Any?, block: suspend () -> String) = c.userInput(s as OldControl.Session?, block)
        override suspend fun resize(block: suspend () -> Boolean) = c.reconfigure(block)
        override suspend fun end(s: Any?, ok: suspend () -> Boolean) = c.end(s as OldControl.Session?, ok)
        override suspend fun close() = c.close()
    }

    /** Three tasks, two hands and a turning screen, all at once, for a minute each. */
    @Test fun whoHoldsTheScreen() {
        val seen = mutableMapOf<String, Int>()
        for (seed in 0 until 2_000) {
            val told = listOf(false, true).map { new ->
                val log = mutableListOf<String>()
                runTest {
                    val c = control(new) { log += "$currentTime lift" }
                    val sessions = mutableListOf<Any>()
                    fun note(what: String) { log += "$currentTime $what ${c.told}"; seen.merge(what.substringBefore(' '), 1, Int::plus) }
                    val jobs = List(6) { who ->
                        launch {
                            val r = Random(seed * 10 + who); val eyes = if (who == 1) c.observer() else null
                            suspend fun step() {
                                val looks = r.nextInt(3) == 0; val refresh = looks || r.nextInt(3) == 0; val fresh = r.nextInt(5) > 0; val ms = 7L * r.nextInt(8) + who; val fails = r.nextInt(12) == 0; val nested = r.nextInt(6) == 0
                                try {
                                    c.step(looks, refresh, fresh, eyes) {
                                        note("step$who"); delay(ms); if (nested) c.step(false, false, true, eyes) { note("nested$who") }; if (fails) error("bad step"); note("stepped$who")
                                    }
                                } catch (e: IllegalStateException) { if (e is CancellationException) throw e; note("failed$who") } catch (e: CancellationException) { throw e } catch (e: Exception) { note("interrupted$who ${e.message}") }
                            }
                            repeat(6) {
                                delay(10L * r.nextInt(12) + who)
                                when {
                                    who < 3 -> if (r.nextInt(3) == 0) try {
                                        c.plan(if (r.nextBoolean()) "a" else "b") { repeat(3) { step(); delay(5L * r.nextInt(9)) } }
                                    } catch (e: CancellationException) { note("planned$who off"); throw e } else step()
                                    who < 5 -> {
                                        val s = c.session().also { sessions += it }
                                        if (r.nextInt(8) == 0) launch { delay(3L * r.nextInt(9)); c.giveUp(s); note("gaveup$who") }
                                        val got = c.begin(r.of(listOf(5L, 30L, 10_000L)), s); note("begin$who $got")
                                        repeat(2) { val t = c.touch(r.of(listOf(null, s, s, sessions[0]))) { delay(4); "touch" }; note("touch$who $t") }
                                        delay(11L * r.nextInt(6))
                                        val ok = r.nextInt(5) > 0
                                        c.end(r.of(listOf(null, s, s))) { delay(2); ok }; note("end$who $ok")
                                    }
                                    else -> { val ok = r.nextInt(3) > 0; val did = c.resize { note("resize"); delay(6); ok }; note("resized $did") }
                                }
                            }
                        }
                    }
                    if (seed % 3 == 0) launch { delay(150L + seed % 200); c.close(); note("closed") }
                    delay(5_000)
                    // Somebody may have kept the screen. Then the others wait for good, on both sides.
                    note("end " + jobs.map { it.isCompleted }); jobs.forEach { it.cancel() }
                }
                log.joinToString("\n")
            }
            assertEquals("$seed", told[0], told[1])
        }
        assertTrue("$seen", seen.keys.size >= 25)
    }
}
