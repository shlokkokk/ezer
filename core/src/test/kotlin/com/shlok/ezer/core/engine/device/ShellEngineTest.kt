package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.adb.AdbConnectionException
import com.shlok.ezer.core.device.adb.AdbPairingException
import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.BuiltinShellStatus.Connecting
import com.shlok.ezer.core.device.shell.BuiltinShellStatus.NotPaired
import com.shlok.ezer.core.device.shell.BuiltinShellStatus.Running
import com.shlok.ezer.core.device.shell.BuiltinShellStatus.WirelessDebuggingOff
import com.shlok.ezer.core.device.shell.HelperRestart
import com.shlok.ezer.core.device.shell.PairingDiscovery
import com.shlok.ezer.core.device.shell.RootStart
import com.shlok.ezer.core.device.shell.ShizukuPlatformState
import com.shlok.ezer.core.device.shell.SuAnswer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

@OptIn(ExperimentalCoroutinesApi::class)
class ShellEngineTest {
    private inner class World(private val scope: TestScope, setUp: ShellSim.() -> Unit) {
        val sim = ShellSim(scope.backgroundScope) { scope.currentTime }.apply(setUp)
        val auto = WirelessAutoOn({ sim.wantsAuto }, { true }, sim::wireless, { sim.turnOn() }, now = { scope.currentTime })
        val engine = ShellEngine(sim, sim.helper, scope.backgroundScope, StandardTestDispatcher(scope.testScheduler), autoOn = auto)
        val status get() = engine.status.value

        fun pass(ms: Long) {
            scope.advanceTimeBy(ms)
            scope.runCurrent()
        }

        fun go(ms: Long = 0) = apply {
            engine.start()
            pass(ms)
        }

        fun inBackground(action: suspend ShellEngine.() -> Unit) = scope.backgroundScope.launch { engine.action() }
    }

    private fun failed(why: BuiltinShellFailure) = BuiltinShellStatus.Failed(why)
    private val shizukuReady = ShizukuPlatformState(installed = true, running = true, permissionGranted = true)

    private fun world(setUp: ShellSim.() -> Unit = {}, test: World.(TestScope) -> Unit) = runTest { World(this, setUp).test(this) }

    // Retries

    @Test
    fun `a failing start is tried again after 2, 4, 8 and 16 seconds and stops at the fifth failure`() =
        world({ known = true; launch = Launch.Unreachable }) {
            go(3_600_000)
            val starts = sim.times("wireless")
            assertEquals(5, starts.size)
            assertEquals(listOf(2_100L, 4_100L, 8_100L, 16_100L), starts.zipWithNext { a, b -> b - a })
            assertEquals(failed(BuiltinShellFailure.ConnectFailed), status)
        }

    @Test
    fun `a failure that needs the user is not tried again`() {
        fun phone(setUp: ShellSim.() -> Unit) = setUp
        val cases = listOf(
            phone { launch = Launch.Refused } to failed(BuiltinShellFailure.AuthorizationRevoked),
            phone { launch = Launch.KeyBroken } to failed(BuiltinShellFailure.KeyUnreadable),
            phone { launch = Launch.Unreachable; wifi = false } to failed(BuiltinShellFailure.NoWifi),
            phone { wireless = false } to WirelessDebuggingOff,
        )
        for ((setUp, end) in cases) world({ known = true; setUp() }) {
            go(3_600_000)
            assertEquals(end, status)
            assertTrue("${sim.log}", sim.times("wireless").size <= 1)
        }
    }

    @Test
    fun `the user's retry starts at once and counts from the beginning`() = world({ known = true; launch = Launch.Unreachable }) {
        go(3_600_000)
        inBackground { retry() }
        pass(0)
        assertEquals(Connecting, status)
        pass(3_600_000)
        assertEquals(10, sim.times("wireless").size)
    }

    @Test
    fun `a helper that dies at once over and over is not started for ever`() = world({ known = true }) {
        go(3_200)
        assertEquals(Running, status)
        repeat(400) {
            if (sim.helper.value != null) sim.helper.value = null
            pass(1_000)
            engine.need()
        }
        assertTrue("${sim.times("wireless")}", sim.times("wireless").size < 45)
        val before = sim.log.size
        sim.helper.value = null
        inBackground { retry() }
        pass(500)
        assertTrue(sim.log.size > before)
    }

    // The cases of the helper's life

    @Test
    fun `an old helper that reports within three seconds is taken and nothing is started`() = world({ known = true }) {
        go(2_900)
        assertEquals(Connecting, status)
        sim.helper.value = Any()
        pass(60_000)
        assertEquals(Running, status)
        assertEquals(emptyList<String>(), sim.log)
    }

    @Test
    fun `a helper that arrives while a start runs does not end that start`() = world({ known = true; shizuku = shizukuReady; launchTakesMs = 2_000 }) {
        go(500)
        assertEquals(1, sim.running)
        sim.helper.value = "with root"
        pass(100)
        assertEquals(Running, status)
        assertEquals("the start goes on", 1, sim.running)
        pass(5_000)
        assertTrue("the second helper replaced the first", sim.helper.value != "with root")
        assertEquals(Running, status)
        assertEquals(1, sim.times("shizuku").size)
    }

    @Test
    fun `a USB helper that drops for a moment shows no failure`() = world({ usb = true; helper.value = Any() }) {
        go(10)
        sim.helper.value = null
        pass(2_900)
        assertEquals(Connecting, status)
        sim.helper.value = Any()
        pass(10)
        assertEquals(Running, status)
        sim.helper.value = null
        pass(3_100)
        assertEquals(failed(BuiltinShellFailure.UsbHelperStopped), status)
        assertEquals(HelperRestart.UsbCommand, engine.restart)
    }

    @Test
    fun `the port is asked once for each new USB start, and a refusal is asked again only after a new one`() = world {
        go(10)
        assertEquals(NotPaired, status)
        sim.helper.value = "first"
        pass(10)
        sim.helper.value = "second"
        pass(5_000)
        assertEquals("two quick reports ask once", 1, sim.times("askPort").size)
        sim.helper.value = null
        pass(5_000)
        sim.allowsPort = true
        sim.helper.value = "started again on the computer"
        pass(5_000)
        assertEquals(2, sim.times("askPort").size)
        assertTrue(sim.portAllowed)
        assertEquals(HelperRestart.LocalPort, engine.restart)
        sim.helper.value = null
        pass(1_000)
        sim.helper.value = "again"
        pass(5_000)
        assertEquals("an allowed port is not asked again", 2, sim.times("askPort").size)
    }

    @Test
    fun `refused root goes on wirelessly and is not asked again`() = world({ known = true; root = RootStart.Ready; suSays = SuAnswer.Denied; launch = Launch.Unreachable }) {
        go(3_600_000)
        assertEquals(1, sim.times("root").size)
        assertEquals(5, sim.times("wireless").size)
        assertEquals(RootStart.Denied, sim.root)
    }

    @Test
    fun `root without an answer on record is never asked by surprise`() = world({ root = RootStart.Off }) {
        go(60_000)
        engine.need()
        pass(60_000)
        assertEquals(NotPaired, status)
        assertEquals(emptyList<String>(), sim.log)
    }

    @Test
    fun `a retry after a root refusal asks root first and waits for the answer`() = world({ root = RootStart.Denied; asksRoot = true }) {
        go(10)
        assertEquals(failed(BuiltinShellFailure.RootDenied), status)
        inBackground { retry() }
        pass(20_000)
        assertEquals(1, sim.times("askRoot").size)
        assertEquals(Connecting, status)
        assertEquals(0, sim.times("root").size)
        sim.root = RootStart.Ready
        engine.rootChanged()
        pass(200)
        assertEquals(Running, status)
    }

    @Test
    fun `a wireless switch that Ezer flips itself is no event`() = world({ known = true; wireless = false; wantsAuto = true }) {
        go(3_500)
        assertTrue(auto.writing)
        engine.wirelessDebuggingChanged()
        pass(20_000)
        assertEquals(1, sim.times("switch").size)
        assertEquals(1, sim.times("wireless").size)
        assertEquals(Running, status)
    }

    @Test
    fun `a Wi-Fi that forbids wireless debugging gets one write, then quiet until Wi-Fi changes`() =
        world({ known = true; wireless = false; wantsAuto = true; switchWorks = false }) {
            go(600_000)
            repeat(5) { engine.need(); pass(60_000) }
            assertEquals(1, sim.times("switch").size)
            assertEquals(failed(BuiltinShellFailure.WifiNotAllowed), status)
            sim.switchWorks = true
            engine.wifiAvailable()
            pass(10_000)
            assertEquals(2, sim.times("switch").size)
            assertEquals(Running, status)
        }

    @Test
    fun `Wi-Fi that comes back does nothing while the key is refused`() = world({ known = true; launch = Launch.Refused }) {
        go(60_000)
        val before = sim.log.toList()
        engine.wifiAvailable()
        pass(60_000)
        assertEquals(before, sim.log)
        assertEquals(failed(BuiltinShellFailure.AuthorizationRevoked), status)
    }

    @Test
    fun `Wi-Fi that comes back starts at once when it was missing`() = world({ known = true; launch = Launch.Unreachable; wifi = false }) {
        go(10_000)
        assertEquals(failed(BuiltinShellFailure.NoWifi), status)
        sim.wifi = true
        sim.launch = Launch.Reports
        engine.wifiAvailable()
        pass(200)
        assertEquals(Running, status)
    }

    @Test
    fun `switching wireless debugging on by hand starts the helper`() = world({ known = true; wireless = false }) {
        go(10_000)
        assertEquals(WirelessDebuggingOff, status)
        sim.wireless = true
        engine.wirelessDebuggingChanged()
        pass(200)
        assertEquals(Running, status)
    }

    @Test
    fun `a paired phone that was started by USB comes back wirelessly`() = world({ known = true; usb = true; helper.value = Any() }) {
        go(10)
        assertEquals(HelperRestart.Wireless, engine.restart)
        sim.helper.value = null
        pass(2_200)
        assertEquals(1, sim.times("wireless").size)
        assertEquals(Running, status)
    }

    // Routes

    @Test
    fun `the routes are tried in their order and only the last failure is shown`() =
        world({ known = true; shizuku = shizukuReady; shizukuFailure = BuiltinShellFailure.ShizukuBindFailed; root = RootStart.Ready; portAllowed = true; launch = Launch.Unreachable }) {
            val shown = ArrayList<BuiltinShellStatus>()
            go(0)
            repeat(20) { shown += status; pass(50) }
            assertEquals(listOf("shizuku", "root", "port", "wireless"), sim.log.map { it.substringBefore('@') }.take(4))
            assertEquals(setOf(Connecting, failed(BuiltinShellFailure.ConnectFailed)), shown.toSet())
        }

    @Test
    fun `a Shizuku start that times out is stopped before the next route begins`() = world({ known = true; shizuku = shizukuReady; launch = Launch.Silent }) {
        go(15_200)
        val names = sim.log.map { it.substringBefore('@') }
        assertEquals(listOf("shizuku", "stop", "wireless"), names)
        assertEquals(15_100L, sim.times("stop").single())
    }

    @Test
    fun `a local port that refuses the key is forgotten`() = world({ usb = true; portAllowed = true; launch = Launch.Refused }) {
        go(20_000)
        assertEquals(false, sim.portAllowed)
        assertEquals(failed(BuiltinShellFailure.UsbHelperStopped), status)
        assertEquals(1, sim.times("port").size)
    }

    @Test
    fun `need starts at once, but not beside a start or a wait`() = world({ known = true; launch = Launch.Silent }) {
        go(0)
        engine.need()
        pass(100)
        assertEquals("the wait for an old helper stands", emptyList<String>(), sim.log)
        pass(3_000)
        repeat(20) { engine.need() }
        pass(10)
        assertEquals(1, sim.times("wireless").size)
    }

    // Pairing

    @Test
    fun `a code typed while a start runs is used, and the start is ended`() = world({ known = true; launch = Launch.Silent }) {
        go(3_200)
        assertEquals(Connecting, status)
        sim.launch = Launch.Reports
        inBackground { startPairing("123-456", 4001) }
        pass(400)
        assertEquals(listOf("pair:4001:123456"), sim.log.map { it.substringBefore('@') }.filter { it.startsWith("pair") })
        assertEquals(Running, status)
        assertEquals(1, sim.mostRunning)
    }

    @Test
    fun `the ports are tried in their order, each once, then one fresh search`() = world({
        windows = listOf(4002, 4003, 4001)
        pairAnswers = { _, _ -> AdbPairingException(AdbPairingException.Reason.CONNECT_FAILED, "gone") }
    }) {
        go(0)
        engine.startDiscovery()
        pass(600)
        assertEquals(4002, (engine.pairingDiscovery.value as PairingDiscovery.Found).port)
        sim.windows = listOf(4001, 4009)
        inBackground { startPairing("123456", 4001) }
        pass(6_000)
        assertEquals(listOf(4001, 4002, 4003, 4009), sim.log.filter { it.startsWith("pair") }.map { it.split(':')[1].toInt() })
        assertEquals(failed(BuiltinShellFailure.PairingWindowClosed), status)
        assertEquals(PairingDiscovery.Idle, engine.pairingDiscovery.value)
        assertEquals(false, sim.known)
    }

    @Test
    fun `a wrong code stops at once and keeps the port, also while a new search runs`() = world({
        windows = listOf(4001, 4002)
        pairAnswers = { _, _ -> AdbPairingException(AdbPairingException.Reason.WRONG_CODE, "no") }
    }) {
        go(0)
        engine.startDiscovery()
        pass(600)
        inBackground { startPairing("123456") }
        pass(100)
        assertEquals(1, sim.log.count { it.startsWith("pair") })
        assertEquals(failed(BuiltinShellFailure.WrongCode), status)
        assertEquals(PairingDiscovery.Found(4001), engine.pairingDiscovery.value)
        engine.startDiscovery()
        pass(100)
        assertEquals(PairingDiscovery.Found(4001), engine.pairingDiscovery.value)
    }

    @Test
    fun `a second code while one is on its way is ignored`() = world({ windowTakesMs = 3_000 }) {
        go(0)
        inBackground { startPairing("111111") }
        pass(100)
        inBackground { startPairing("222222", 4001) }
        pass(100)
        assertEquals(0, sim.log.count { it.startsWith("pair:") })
        assertEquals(Connecting, status)
    }

    @Test
    fun `a pairing that is broken off brings the old status back`() = runTest {
        val w = World(this) { windowTakesMs = 3_000 }
        w.go(0)
        val pairing = w.inBackground { startPairing("111111") }
        w.pass(100)
        assertEquals(Connecting, w.status)
        pairing.cancelAndJoin()
        assertEquals(NotPaired, w.status)
        assertEquals(PairingDiscovery.Idle, w.engine.pairingDiscovery.value)
    }

    @Test
    fun `a pairing waits until the search in the background has cleaned up`() = world({ windowTakesMs = 9_000; windows = listOf(4001) }) {
        go(0)
        engine.startDiscovery()
        pass(1_000)
        inBackground { startPairing("123456") }
        pass(1)
        assertEquals("the fresh search starts after the old one ended", listOf(0L, 1_000L), sim.times("search"))
        assertEquals(0, sim.log.count { it.startsWith("pair:") })
    }

    @Test
    fun `an unreadable key is not tried again, and a pairing brings the helper back`() = world({ known = true; launch = Launch.KeyBroken }) {
        go(60_000)
        assertEquals(1, sim.times("wireless").size)
        assertEquals(failed(BuiltinShellFailure.KeyUnreadable), status)
        sim.launch = Launch.Reports
        inBackground { startPairing("123456", 4001) }
        pass(500)
        assertEquals(Running, status)
    }

    // Unpair

    @Test
    fun `unpair with Shizuku ready stays off until the user does something`() = world({ known = true; shizuku = shizukuReady }) {
        go(1_000)
        assertEquals(Running, status)
        inBackground { unpair() }
        pass(600_000)
        engine.need()
        pass(60_000)
        assertEquals(NotPaired, status)
        assertEquals(1, sim.times("shizuku").size)
        assertEquals(null, sim.helper.value)
        inBackground { retry() }
        pass(1_000)
        assertEquals(Running, status)
    }

    @Test
    fun `unpair during a start leaves nothing behind`() = world({ known = true; usb = true; portAllowed = true; launchTakesMs = 2_000 }) {
        go(3_500)
        assertEquals(1, sim.running)
        inBackground { unpair() }
        pass(60_000)
        assertEquals(0, sim.running)
        assertEquals(NotPaired, status)
        assertEquals(listOf(false, false, false), listOf(sim.known, sim.usb, sim.portAllowed))
        assertEquals(HelperRestart.None, engine.restart)
        assertEquals(1, sim.times("forget").size)
    }

    // Trouble

    @Test
    fun `a platform call that breaks never stops the engine`() {
        val names = listOf(
            "paired", "setPaired", "wirelessDebugging", "wifiConnected", "usbStarted", "setUsbStarted", "rootStart", "setRootAnswer", "requestRootStart",
            "shizukuState", "localPortAuthorized", "setLocalPortAuthorized", "stopHelper", "forget", "findPairingPorts", "authorizeLocalPort",
        )
        for (name in names) for (seed in 0 until 12) runTest {
            val r = Random(seed)
            val w = World(this) {
                known = r.nextBoolean()
                usb = !known
                root = if (r.nextBoolean()) RootStart.Ready else RootStart.Denied
                if (r.nextBoolean()) shizuku = shizukuReady
                suSays = SuAnswer.Denied
                asksRoot = true
                launch = Launch.entries[r.nextInt(Launch.entries.size)]
                broken += name
            }
            w.go(1_000)
            w.engine.need()
            w.inBackground { retry() }
            w.pass(1_000)
            w.engine.startDiscovery()
            w.inBackground { startPairing("123456", 4001) }
            w.pass(1_000)
            w.engine.rootChanged(); w.engine.shizukuChanged(); w.engine.wirelessDebuggingChanged(); w.engine.wifiAvailable()
            w.pass(1_000)
            w.sim.helper.value = Any()
            w.pass(10)
            assertEquals("$name $seed", Running, w.status)
            w.inBackground { unpair() }
            w.pass(1_000)
            // Healed, everything works again.
            w.sim.broken.clear()
            w.sim.helper.value = null
            w.sim.launch = Launch.Reports
            w.sim.known = true
            w.pass(1_000)
            w.inBackground { retry() }
            w.pass(80_000)
            assertEquals("$name $seed ${w.sim.log}", Running, w.status)
        }
    }

    @Test
    fun `every kind of crash in a start ends in a shown failure`() {
        for (how in listOf(Launch.Crashes, Launch.Strange, Launch.Silent, Launch.Unreachable))
            for (setUp in listOf<ShellSim.() -> Unit>({ known = true }, { root = RootStart.Ready }, { shizuku = shizukuReady }, { portAllowed = true })) world({ setUp(); launch = how }) {
                go(3_600_000)
                assertTrue("$how $status", status is BuiltinShellStatus.Failed)
                assertTrue("$how ${sim.log}", sim.log.count { !it.startsWith("stop") } <= 5)
            }
    }

    @Test
    fun `the last error is one short line`() {
        assertEquals("AdbConnectionException(PROTOCOL): a b", ShellFailures.line(AdbConnectionException(AdbConnectionException.Reason.PROTOCOL, "a\r\n b")))
        assertEquals("IllegalStateException", ShellFailures.line(IllegalStateException()))
        assertEquals(200, ShellFailures.line(IllegalStateException("x".repeat(500))).substringAfter(": ").length)
    }

    @Test
    fun `in any order of events there is one start at a time, and Running exactly while a helper is there`() {
        for (seed in 0 until 300) runTest {
            val r = Random(seed)
            val w = World(this) {
                known = r.nextBoolean()
                usb = r.nextInt(3) == 0
                wantsAuto = r.nextBoolean()
                windows = listOf(4001)
            }
            w.go(0)
            repeat(60) {
                val sim = w.sim
                when (r.nextInt(14)) {
                    0 -> sim.helper.value = Any()
                    1, 2 -> sim.helper.value = null
                    3 -> sim.launch = Launch.entries[r.nextInt(Launch.entries.size)]
                    4 -> w.inBackground { retry() }
                    5 -> w.engine.need()
                    6 -> { sim.root = RootStart.entries[r.nextInt(6)]; w.engine.rootChanged() }
                    7 -> { sim.shizuku = if (r.nextBoolean()) shizukuReady else ShizukuPlatformState.Unavailable; w.engine.shizukuChanged() }
                    8 -> { sim.wireless = r.nextBoolean(); w.engine.wirelessDebuggingChanged() }
                    9 -> { sim.wifi = r.nextBoolean(); w.engine.wifiAvailable() }
                    10 -> w.inBackground { startPairing("123456", 4001) }
                    11 -> if (r.nextInt(3) == 0) w.inBackground { unpair() }
                    12 -> w.engine.startDiscovery()
                    else -> sim.launchTakesMs = r.nextLong(0, 3_000)
                }
                w.pass(listOf(0L, 10L, 900L, 5_000L, 30_000L)[r.nextInt(5)])
                assertEquals("seed $seed ${sim.log}", sim.helper.value != null, w.status == Running)
            }
            assertTrue("seed $seed", w.sim.mostRunning <= 1)
            w.sim.launch = Launch.Unreachable
            w.sim.root = RootStart.Off
            w.sim.shizuku = ShizukuPlatformState.Unavailable
            // Late helpers from before may still come.
            w.pass(30_000)
            w.sim.helper.value = null
            w.pass(3_600_000)
            val quiet = w.sim.log.size
            w.pass(3_600_000)
            assertEquals("seed $seed: it comes to rest", quiet, w.sim.log.size)
            assertTrue("seed $seed ${w.status}", w.status != Connecting && w.status != Running)
        }
    }

    // The shared link

    @Test
    fun `the link follows the helper, asks for a new one, and lets go once`() = runTest {
        val source = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
        val released = ArrayList<String>()
        var asked = 0
        val link = ShellLink(source, backgroundScope, { released += it }) { asked++ }
        link.reconnect()
        assertEquals("not bound yet", 0, asked)
        link.bind(); link.bind()
        runCurrent()
        assertEquals(1, asked)
        assertEquals("never seen is not dropped", false, link.dropped.value)
        source.value = "a"; runCurrent()
        source.value = null; runCurrent()
        assertEquals(listOf(true, 2), listOf(link.dropped.value, asked))
        source.value = "b"; runCurrent()
        assertEquals(listOf("b", false), listOf(link.shell.value, link.dropped.value))
        link.unbind(); link.unbind()
        assertEquals(listOf("b"), released)
        source.value = "c"; runCurrent()
        assertEquals(null, link.shell.value)
    }
}
