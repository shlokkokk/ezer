package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.adb.AdbPairingException
import com.shlok.ezer.core.device.shell.BuiltinShellControl
import com.shlok.ezer.core.device.shell.BuiltinShellEngine
import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.RootStart
import com.shlok.ezer.core.device.shell.ShizukuPlatformState
import com.shlok.ezer.core.device.shell.SuAnswer
import com.shlok.ezer.core.device.shell.WirelessDebuggingAutoOn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The state machine of the helper, old against new, through the same random days of the same phones. */
@OptIn(ExperimentalCoroutinesApi::class)
class ShellEngineOldNewTest {
    private interface Machine {
        val control: BuiltinShellControl
        val lastError: String?
        fun start()
        fun need()
        fun rootChanged()
        fun shizukuChanged()
        fun wirelessDebuggingChanged()
        fun wifiAvailable()
    }

    private fun old(sim: ShellSim, scope: CoroutineScope, scheduler: TestCoroutineScheduler): Machine {
        val io = StandardTestDispatcher(scheduler)
        val auto = WirelessDebuggingAutoOn({ sim.wantsAuto }, { true }, sim::wireless, { sim.turnOn() }, now = { scheduler.currentTime })
        val e = BuiltinShellEngine(sim, sim.helper, scope, io, autoOn = auto)
        return object : Machine {
            override val control = e
            override val lastError get() = e.lastError
            override fun start() = e.start()
            override fun need() = e.need()
            override fun rootChanged() = e.rootChanged()
            override fun shizukuChanged() = e.shizukuChanged()
            override fun wirelessDebuggingChanged() = e.wirelessDebuggingChanged()
            override fun wifiAvailable() = e.wifiAvailable()
        }
    }

    private fun new(sim: ShellSim, scope: CoroutineScope, scheduler: TestCoroutineScheduler): Machine {
        val io = StandardTestDispatcher(scheduler)
        val auto = WirelessAutoOn({ sim.wantsAuto }, { true }, sim::wireless, { sim.turnOn() }, now = { scheduler.currentTime })
        val e = ShellEngine(sim, sim.helper, scope, io, autoOn = auto)
        return object : Machine {
            override val control = e
            override val lastError get() = e.lastError
            override fun start() = e.start()
            override fun need() = e.need()
            override fun rootChanged() = e.rootChanged()
            override fun shizukuChanged() = e.shizukuChanged()
            override fun wirelessDebuggingChanged() = e.wirelessDebuggingChanged()
            override fun wifiAvailable() = e.wifiAvailable()
        }
    }

    private class World(make: (ShellSim, CoroutineScope, TestCoroutineScheduler) -> Machine, seed: Int) {
        val scope = TestScope()
        val sim = ShellSim(scope.backgroundScope) { scope.currentTime }.apply { setUp(Random(seed)) }
        val machine = make(sim, scope.backgroundScope, scope.testScheduler)

        fun settle(ms: Long) {
            scope.advanceTimeBy(ms)
            scope.runCurrent()
        }

        fun picture() = listOf(machine.control.status.value, machine.control.pairingDiscovery.value, machine.control.restart, sim.usb, sim.portAllowed, sim.known)
    }

    private fun act(w: World, r: Random): String {
        val m = w.machine
        val sim = w.sim
        val what = r.nextInt(18)
        fun later(action: suspend () -> Unit) { w.scope.backgroundScope.launch { action() } }
        return when (what) {
            0, 1 -> "helper gone".also { sim.helper.value = null }
            2 -> "helper there".also { sim.helper.value = Any() }
            3 -> "need".also { m.need() }
            4 -> "retry".also { later { m.control.retry() } }
            5 -> { sim.launch = Launch.entries[r.nextInt(Launch.entries.size)]; "starts will be ${sim.launch}" }
            6 -> { sim.wifi = !sim.wifi; if (sim.wifi) m.wifiAvailable(); "wifi ${sim.wifi}" }
            7 -> { sim.wireless = !(sim.wireless ?: false); m.wirelessDebuggingChanged(); "wireless ${sim.wireless}" }
            8 -> { sim.root = RootStart.entries[r.nextInt(RootStart.entries.size)]; m.rootChanged(); "root ${sim.root}" }
            9 -> { val on = r.nextBoolean(); sim.shizuku = ShizukuPlatformState(true, on, on); m.shizukuChanged(); "shizuku $on" }
            10 -> { sim.windows = listOf(listOf(), listOf(4001), listOf(4001, 4002))[r.nextInt(3)]; "windows ${sim.windows}" }
            11 -> "discovery".also { m.control.startDiscovery() }
            12 -> "no discovery".also { m.control.stopDiscovery() }
            13, 14 -> { val p = listOf(null, 4003)[r.nextInt(2)]; later { sim.pairings++; try { m.control.startPairing("123456", p) } finally { sim.pairings-- } }; "pair $p" }
            15 -> { sim.wantsAuto = r.nextBoolean(); sim.switchWorks = r.nextBoolean(); "auto ${sim.wantsAuto} ${sim.switchWorks}" }
            16 -> if (r.nextInt(3) == 0) "unpair".also { later { m.control.unpair() } } else "nothing"
            else -> { sim.wrongCodes = r.nextInt(3); "wrong ${sim.wrongCodes}" }
        }
    }

    @Test
    fun `old and new live through the same days in the same way`() {
        val d = Differences("shell", RUNNING, CODE, FORGET, KEY, GONE, ROOT, WIRELESS, WIFI, RETRY, OFF, REFUSED)
        var sameDays = 0
        for (seed in 0 until 600) {
            val a = World(::old, seed)
            val b = World(::new, seed)
            val ra = Random(seed + 1)
            val rb = Random(seed + 1)
            val story = ArrayList<String>()
            var codeInBetween = false
            var goneDuringStart = false
            var retried = false
            var retryInBetween = false
            d.same("first status", a.picture(), b.picture(), "seed $seed")
            a.machine.start()
            b.machine.start()
            var wait = Random(seed).nextLong(0, 6_000)
            val waits = Random(seed + 2)
            for (step in 0 until 14) {
                a.settle(wait); b.settle(wait)
                val before = d.wrongCount
                val (pa, pb) = a.picture() to b.picture()
                val why = {
                    when {
                        b.sim.helper.value != null && pb[0] == BuiltinShellStatus.Running && pa[0] != pb[0] -> RUNNING
                        codeInBetween -> CODE
                        story.any { it.startsWith("unpair") } && "stop" in b.sim.log.joinToString() -> FORGET
                        pb[0] == BuiltinShellStatus.Failed(BuiltinShellFailure.KeyUnreadable) -> KEY
                        goneDuringStart -> GONE
                        retryInBetween -> RETRY
                        story.lastOrNull().orEmpty().startsWith("wireless false") && BuiltinShellStatus.WirelessDebuggingOff in setOf(pa[0], pb[0]) -> OFF
                        "askRoot" in b.sim.log.joinToString() && pa[0] == BuiltinShellStatus.Connecting -> ROOT
                        story.lastOrNull().orEmpty().startsWith("wireless true") && (b.sim.root == RootStart.Ready || b.sim.shizuku.ready) -> WIRELESS
                        story.any { it.startsWith("wifi true") } -> WIFI
                        story.lastOrNull().orEmpty().startsWith("retry") && pa[0] == BuiltinShellStatus.Failed(BuiltinShellFailure.UsbHelperStopped) && SuProbeHelper.failureOf(b.sim.root) != null -> REFUSED
                        else -> null
                    }
                }
                d.same("picture after ${story.lastOrNull()?.substringBefore('@')}", pa, pb, "seed $seed t=${a.scope.currentTime} $story\n    old ${a.sim.log}\n    new ${b.sim.log}", why)
                d.same("work after ${story.lastOrNull()?.substringBefore('@')}", a.sim.log, b.sim.log, "seed $seed $story", why)
                if (d.wrongCount != before || pa != pb || a.sim.log != b.sim.log) break
                if (step == 13) sameDays++
                val during = a.sim.pairings + b.sim.pairings > 0
                val status = b.machine.control.status.value
                val working = status == BuiltinShellStatus.Connecting || status is BuiltinShellStatus.Failed && ShellFailures.retryable(status.reason)
                val launching = b.sim.running > 0
                story += act(a, ra)
                val last = story.last()
                if (working && last.startsWith("pair") || during && last != "nothing") codeInBetween = true
                if (launching && last == "helper gone") goneDuringStart = true
                if (retried && status == BuiltinShellStatus.Connecting && EVENTS.any(last::startsWith)) retryInBetween = true
                if (last == "retry") retried = true
                story[story.lastIndex] = "$last@${a.scope.currentTime}"
                act(b, rb)
                wait = listOf(0L, 50L, 700L, 2_500L, 4_000L, 20_000L, 70_000L)[waits.nextInt(7)]
            }
            a.scope.backgroundScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            b.scope.backgroundScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        }
        d.check()
        assertTrue("$sameDays of 600 days are the same to the end", sameDays > 300)
    }

    private companion object {
        const val RUNNING = "a helper that is there is always shown as running"
        const val CODE = "a code typed while a start runs is used at once"
        const val FORGET = "after unpair nothing starts by itself"
        const val GONE = "a start that still runs goes on when the helper goes"
        const val ROOT = "the wait for root's answer ends after 65 s"
        const val WIRELESS = "switching wireless debugging on starts at once, also when another way comes first"
        const val WIFI = "Wi-Fi that comes back starts the count of failures anew"
        const val RETRY = "what changes during a user's retry counts at once, not after the running launch"
        const val REFUSED = "root's refusal stays shown after a retry"
        const val OFF = "a switch turned off is shown when it explains the failure"
        val EVENTS = listOf("root", "shizuku", "wireless true", "retry")
        const val KEY = "an unreadable key is named on every way"

        fun ShellSim.setUp(r: Random) {
            known = r.nextInt(3) != 0
            usb = !known && r.nextInt(3) == 0
            portAllowed = usb && r.nextBoolean()
            wireless = listOf(true, true, true, false, null)[r.nextInt(5)]
            wifi = r.nextInt(4) != 0
            root = if (r.nextInt(3) == 0) RootStart.entries[r.nextInt(RootStart.entries.size)] else RootStart.Off
            if (r.nextInt(3) == 0) shizuku = r.nextBoolean().let { ShizukuPlatformState(true, it, it) }
            launch = Launch.entries[r.nextInt(Launch.entries.size)]
            suSays = listOf(SuAnswer.Granted, SuAnswer.Granted, SuAnswer.Denied, SuAnswer.NoAnswer, null)[r.nextInt(5)]
            shizukuFailure = if (r.nextInt(4) == 0) BuiltinShellFailure.ShizukuBindFailed else null
            allowsPort = r.nextBoolean()
            asksRoot = r.nextBoolean()
            wantsAuto = r.nextBoolean()
            switchWorks = r.nextBoolean()
            windows = listOf(listOf(), listOf(4001), listOf(4001, 4002))[r.nextInt(3)]
            wrongCodes = r.nextInt(3)
            pairAnswers = { port, _ ->
                when {
                    wrongCodes == 1 && port == 4001 -> AdbPairingException(AdbPairingException.Reason.WRONG_CODE, "no")
                    wrongCodes == 2 && port != 4002 -> AdbPairingException(AdbPairingException.Reason.CONNECT_FAILED, "gone")
                    else -> null
                }
            }
            if (r.nextInt(4) == 0) helper.value = Any()
        }
    }
}
