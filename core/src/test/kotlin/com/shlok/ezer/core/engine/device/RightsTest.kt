package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.shell.A11yObservation
import com.shlok.ezer.core.device.shell.AccessibilityRepair
import com.shlok.ezer.core.device.shell.AutoOnBlock
import com.shlok.ezer.core.device.shell.AutoOnGate
import com.shlok.ezer.core.device.shell.AutoOnSkip
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.PermissionResult
import com.shlok.ezer.core.device.shell.RecoveryCapability
import com.shlok.ezer.core.device.shell.RecoveryCapability.Accessibility
import com.shlok.ezer.core.device.shell.RecoveryCapability.AutoWirelessDebugging
import com.shlok.ezer.core.device.shell.RecoveryCapability.BatteryWhitelist
import com.shlok.ezer.core.device.shell.RecoveryCapability.RestoreAfterReboot
import com.shlok.ezer.core.device.shell.RecoveryConsent
import com.shlok.ezer.core.device.shell.RecoveryConsentStore
import com.shlok.ezer.core.device.shell.RecoveryInputs
import com.shlok.ezer.core.device.shell.RecoveryOutcome
import com.shlok.ezer.core.device.shell.RecoveryPermissions
import com.shlok.ezer.core.device.shell.RepairOutcome
import com.shlok.ezer.core.device.shell.RepairPhase
import com.shlok.ezer.core.device.shell.RestoreWish
import com.shlok.ezer.core.device.shell.ShellCommandRunner
import com.shlok.ezer.core.device.shell.StopReason
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Rights, the accessibility list, the repair of our service and the wireless switch. */
@OptIn(ExperimentalCoroutinesApi::class)
class RightsTest {
    private val talkBack = "com.google.talkback/.TalkBackService"
    private val ours = CommandQuoting.accessibilityService(APP)

    private class Consents(start: RecoveryConsent = RecoveryConsent()) : RecoveryConsentStore {
        override val consent = MutableStateFlow(start)
        override fun save(consent: RecoveryConsent) { this.consent.value = consent }
    }

    /** Android's settings behind a shell. [answers] replaces the answer to the n-th read of the list. */
    private class Settings(var list: String?) : ShellCommandRunner {
        val commands = ArrayList<String>()
        val writes get() = commands.filter { "put" in it || "delete" in it }
        var answers = mapOf<Int, String?>()
        var failing = emptySet<String>()
        var onRead: (Int) -> Unit = {}
        var on = true
        private var reads = 0

        override suspend fun exec(command: String): String {
            val checked = command.endsWith(" 2>&1; echo __ezer_exit=\$?")
            val bare = command.removeSuffix(" 2>&1; echo __ezer_exit=\$?")
            commands += bare
            if (failing.any { it in bare }) return "Failure\n__ezer_exit=255\n"
            var out = ""
            when {
                bare.startsWith("settings get") -> {
                    val n = reads++
                    onRead(n)
                    if (n in answers) return answers[n] ?: throw IllegalStateException("the helper is gone")
                    out = "${list ?: "null"}\n"
                }
                bare.startsWith("settings delete") -> list = null
                bare.startsWith("settings put secure enabled_accessibility_services ") -> list = bare.substringAfter("services ").removeSurrounding("'")
                bare == CommandQuoting.ENABLE_ACCESSIBILITY -> on = true
                bare.endsWith("accessibility_enabled 0") -> on = false
            }
            return if (checked) "$out${CommandQuoting.EXIT_MARK}0\n" else out
        }
    }

    private fun engine(shell: ShellCommandRunner?, store: Consents = Consents()) = RecoveryPermissionsEngine({ shell }, store, APP)

    private val unreadable = mapOf(
        "nothing" to "", "no mark" to "$talkBack\n", "error text" to "cmd: Failure calling service settings: Broken pipe (32)\n__ezer_exit=1\n",
        "error text with a good code" to "cmd: Failure calling service settings: Broken pipe (32)\n__ezer_exit=0\n", "cut" to "com.google.talk", "crash" to null,
        "bad code" to "$talkBack\n__ezer_exit=1\n",
    )

    // The list

    @Test
    fun `an unreadable list is never written back`() = runTest {
        for ((name, answer) in unreadable) {
            val shell = Settings(talkBack).apply { answers = mapOf(0 to answer) }
            for (action in listOf<suspend RecoveryPermissionsEngine.() -> PermissionResult>({ set(Accessibility, true) }, { restartAccessibility(1_000) })) {
                shell.answers = (0..9).associateWith { answer }
                assertTrue(name, engine(shell).action() is PermissionResult.Failed)
            }
            val granted = Consents(RecoveryConsent(applied = setOf(Accessibility)))
            assertTrue(name, engine(shell, granted).set(Accessibility, false) is PermissionResult.Failed)
            assertTrue("$name: still ours to take back", granted.consent.value.isApplied(Accessibility))
            assertEquals(name, emptyList<String>(), shell.writes)
        }
    }

    @Test
    fun `an unreadable list during the restart gap puts the first list back`() = runTest {
        for ((name, answer) in unreadable) {
            val shell = Settings("$talkBack:$ours").apply { answers = mapOf(1 to answer) }
            assertEquals(name, PermissionResult.Done, engine(shell).restartAccessibility(1_000))
            assertEquals(name, "$talkBack:$ours", shell.list)
        }
    }

    @Test
    fun `a service that comes on during the gap is kept, and ours returns after exactly the gap`() = runTest {
        val shell = Settings("$talkBack:$ours")
        shell.onRead = { if (it == 1) { assertEquals(1_000L, currentTime); assertEquals(talkBack, shell.list); shell.list = "$talkBack:a.b/.New" } }
        assertEquals(PermissionResult.Done, engine(shell).restartAccessibility(1_000))
        assertEquals("$talkBack:a.b/.New:$ours", shell.list)
    }

    @Test
    fun `a cancel during the gap still puts ours back`() = runTest {
        for (at in listOf(0L, 1L, 500L, 999L, 1_000L)) {
            val shell = Settings("$talkBack:$ours")
            val job = launch { engine(shell).restartAccessibility(1_000) }
            runCurrent()
            advanceTimeBy(at)
            job.cancelAndJoin()
            assertEquals("$at", "$talkBack:$ours", shell.list)
        }
    }

    @Test
    fun `a failed write is told, and ours is put back all the same`() = runTest {
        val shell = Settings("$talkBack:$ours").apply { failing = setOf("services '$talkBack'") }
        assertTrue(engine(shell).restartAccessibility(1_000) is PermissionResult.Failed)
        assertEquals("$talkBack:$ours", shell.list)
    }

    @Test
    fun `other people's services survive every way on and off`() = runTest {
        val others = (1..20).map { "pkg$it/.S$it" } + listOf(talkBack, talkBack)
        for (start in listOf(null, "", talkBack, others.joinToString(":"), "::$talkBack: a/b ")) {
            val shell = Settings(start)
            val rights = engine(shell)
            assertEquals(PermissionResult.Done, rights.set(Accessibility, true))
            assertEquals(AccessibilityListOps.entries(start) + ours, AccessibilityListOps.entries(shell.list))
            assertTrue(shell.on)
            assertEquals(PermissionResult.Done, rights.set(Accessibility, false))
            assertEquals(AccessibilityListOps.entries(start), AccessibilityListOps.entries(shell.list))
            assertEquals("accessibility stays on for the others", AccessibilityListOps.entries(start).isNotEmpty(), shell.on)
        }
        val long = "$APP/com.shlok.ezer.a11y.EzerAccessibilityService"
        assertTrue(AccessibilityListOps.contains("$talkBack:$long", "$APP/.a11y.EzerAccessibilityService"))
        assertEquals("com.shlok.ezer.debug/com.shlok.ezer.a11y.EzerAccessibilityService", CommandQuoting.accessibilityService("com.shlok.ezer.debug"))
    }

    // Rights

    @Test
    fun `a wish without a shell is kept, a right that is not there goes at once, one that is there stays`() = runTest {
        val store = Consents(RecoveryConsent(applied = setOf(BatteryWhitelist)))
        val rights = engine(null, store)
        assertEquals(PermissionResult.NoRunner, rights.set(Accessibility, true))
        assertTrue(store.consent.value.wants(Accessibility))
        assertEquals(PermissionResult.Done, rights.set(RestoreAfterReboot, false))
        assertFalse(store.consent.value.wants(RestoreAfterReboot))
        assertEquals(PermissionResult.NoRunner, rights.set(BatteryWhitelist, false))
        assertEquals(PermissionResult.NoRunner, rights.revokeAll())
        assertTrue("Android still grants it", store.consent.value.isApplied(BatteryWhitelist))
    }

    @Test
    fun `one failure does not stop the others, the first one is returned and each is kept`() = runTest {
        val shell = Settings(talkBack).apply { failing = setOf("whitelist", "pm grant") }
        val store = Consents()
        val rights = engine(shell, store)
        assertEquals(PermissionResult.Failed("${CommandQuoting.whitelistAdd(APP)}: Failure"), rights.applyPending())
        assertEquals(setOf(Accessibility), store.consent.value.applied)
        assertEquals(setOf(BatteryWhitelist, RestoreAfterReboot, AutoWirelessDebugging), rights.autoFailed.value.keys)
        shell.failing = emptySet()
        assertEquals(PermissionResult.Done, rights.applyPending())
        assertEquals(emptyMap<RecoveryCapability, String>(), rights.autoFailed.value)
        val before = shell.commands.size
        assertEquals(PermissionResult.Done, rights.applyPending())
        assertEquals("nothing is granted twice", before, shell.commands.size)
    }

    @Test
    fun `the shared right goes only with its last user`() = runTest {
        val shell = Settings(null)
        val rights = engine(shell, Consents(RecoveryConsent(applied = setOf(RestoreAfterReboot, AutoWirelessDebugging))))
        rights.set(RestoreAfterReboot, false)
        assertEquals(0, shell.commands.count { "revoke" in it })
        rights.set(AutoWirelessDebugging, false)
        assertEquals(1, shell.commands.count { "revoke" in it })
    }

    @Test
    fun `an unknown exit code is no success`() = runTest {
        val store = Consents()
        assertTrue(engine({ "granted, probably" }, store).set(BatteryWhitelist, true) is PermissionResult.Failed)
        assertFalse(store.consent.value.isApplied(BatteryWhitelist))
    }

    @Test
    fun `rights are applied each time the helper runs, and never two at a time`() = runTest {
        val store = Consents()
        var now = 0
        var most = 0
        val slow = ShellCommandRunner { now++; most = maxOf(most, now); delay(10); now--; "null\n__ezer_exit=0" }
        val rights = engine(slow, store)
        val status = MutableStateFlow<BuiltinShellStatus>(BuiltinShellStatus.Connecting)
        backgroundScope.launch { rights.applyWhenRunning(status) }
        advanceTimeBy(1_000)
        assertEquals(emptySet<RecoveryCapability>(), store.consent.value.applied)
        status.value = BuiltinShellStatus.Running
        listOf(async { rights.applyPending() }, async { rights.restartAccessibility(5) }, async { rights.set(BatteryWhitelist, true) }).forEach { it.await() }
        advanceTimeBy(1_000)
        assertEquals(RecoveryCapability.entries.toSet(), store.consent.value.applied)
        assertEquals(1, most)
    }

    @Test
    fun `old and new give and take the rights with the same commands`() = runTest {
        val d = Differences("rights", KEPT, STALE, PUT_BACK, WISH)
        for (seed in 0 until 400) {
            val revokes = HashSet<Int>()
            val story = ArrayList<String>()
            suspend fun play(old: Boolean): List<Any?> {
                val r = Random(seed)
                val shell = Settings(listOf(null, "", talkBack, "$talkBack:$ours", ours, "a/.b:$ours:$talkBack")[r.nextInt(6)])
                shell.failing = listOf("whitelist", "pm grant", "pm revoke", "accessibility_enabled").filter { r.nextInt(6) == 0 }.toSet()
                val store = Consents(RecoveryConsent(RecoveryCapability.entries.filter { r.nextInt(3) == 0 }.toSet()))
                var there = true
                val runner = { shell.takeIf { there } }
                val a = RecoveryPermissions(runner, store, APP)
                val b = RecoveryPermissionsEngine(runner, store, APP)
                val told = ArrayList<Any?>()
                repeat(6) {
                    there = r.nextInt(5) != 0
                    val (c, on) = RecoveryCapability.entries[r.nextInt(4)] to r.nextBoolean()
                    val op = r.nextInt(5)
                    if (old) story += "there=$there op=$op $c $on ${store.consent.value} ${a.autoFailed.value.keys} ${shell.failing}"
                    told += when (op) {
                        0, 1 -> if (old) a.set(c, on) else b.set(c, on)
                        2 -> if (old) a.applyPending() else b.applyPending()
                        3 -> if (old) a.restartAccessibility(10) else b.restartAccessibility(10)
                        else -> { there = true; revokes += told.size + 1; if (old) a.revokeAll() else b.revokeAll() }
                    }
                    told += store.consent.value
                    told += if (old) a.autoFailed.value else b.autoFailed.value
                }
                return told + listOf(shell.list, shell.on, shell.commands)
            }
            val (a, b) = play(true) to play(false)
            // From a right that could not be taken back on, the two know different things.
            val first = a.indices.firstOrNull { a[it] != b[it] } ?: continue
            d.same("step $first of ${a.size}", a[first], b[first], "seed $seed ${story.take(first / 3 + 1).joinToString("\n     ")}") { 
                val (o, n) = (a[first] as? Map<*, *>) to (b[first] as? Map<*, *>)
                when {
                    first in revokes && b[first - 1] is PermissionResult.Failed -> KEPT
                    o != null && n != null && o.keys.containsAll(n.keys) && "op=" in story[first / 3] && " false " in story[first / 3] -> STALE
                    first % 3 == 1 && b[first - 1] is PermissionResult.Failed && " true Rec" in story[first / 3] -> WISH
                    story.take(first / 3 + 1).any { "op=3" in it && it.endsWith("accessibility_enabled]") } -> PUT_BACK
                    else -> null
                }
            }
        }
        d.check()
    }

    // Repair

    private class Phone(val service: MutableStateFlow<A11yObservation> = MutableStateFlow(A11yObservation(enabled = true, connected = true))) {
        val helper = MutableStateFlow<BuiltinShellStatus>(BuiltinShellStatus.Running)
        val unlocked = MutableStateFlow(true)
        val restarts = ArrayList<Pair<Long, Long>>()
        fun lose(enabled: Boolean = true) { service.value = A11yObservation(enabled, connected = false) }
        fun back() { service.value = A11yObservation(enabled = true, connected = true) }
    }

    @Test
    fun `a lost service is restarted twice at most, with the waits of the plan, until it connects again`() = runTest {
        val p = Phone()
        val repair = AccessibilityRepairEngine({ gap -> p.restarts += currentTime to gap; delay(gap); PermissionResult.Done }, { RecoveryConsent() }, now = { currentTime })
        backgroundScope.launch { repair.watch(p.service, p.helper, p.unlocked) }
        runCurrent()
        p.lose()
        advanceTimeBy(600_000)
        assertEquals(listOf(3_000L to 1_000L, 17_000L to 2_000L), p.restarts)
        assertEquals(RepairOutcome(false, 27_000, 2, null), repair.last.value)
        assertEquals(RepairPhase.Idle, repair.phase.value)
        p.helper.value = BuiltinShellStatus.Connecting; runCurrent()
        p.helper.value = BuiltinShellStatus.Running
        advanceTimeBy(600_000)
        assertEquals("a new helper changes nothing", 2, p.restarts.size)
        p.back(); runCurrent(); p.lose()
        advanceTimeBy(3_500)
        assertEquals(3, p.restarts.size)
        p.back()
        advanceTimeBy(1_000)
        assertTrue(repair.last.value!!.restarted)
    }

    @Test
    fun `a service that comes back by itself is left alone`() = runTest {
        val p = Phone()
        val repair = AccessibilityRepairEngine({ gap -> p.restarts += currentTime to gap; PermissionResult.Done }, { RecoveryConsent() })
        backgroundScope.launch { repair.watch(p.service, p.helper, p.unlocked) }
        runCurrent()
        p.lose()
        advanceTimeBy(2_900)
        p.back()
        advanceTimeBy(60_000)
        assertEquals(emptyList<Any>(), p.restarts)
    }

    @Test
    fun `no repair before the unlock, without a shell or against the user's will`() = runTest {
        for (case in listOf("locked", "no helper", "declined")) {
            val p = Phone()
            var consent = RecoveryConsent()
            when (case) {
                "locked" -> p.unlocked.value = false
                "no helper" -> p.helper.value = BuiltinShellStatus.NotPaired
                else -> consent = consent.chose(Accessibility, false)
            }
            val repair = AccessibilityRepairEngine({ gap -> p.restarts += currentTime to gap; PermissionResult.Done }, { consent })
            val job = launch { repair.watch(p.service, p.helper, p.unlocked) }
            runCurrent()
            p.lose()
            advanceTimeBy(60_000)
            assertEquals(case, emptyList<Any>(), p.restarts)
            assertEquals(case, RepairPhase.Idle, repair.phase.value)
            job.cancelAndJoin()
        }
    }

    @Test
    fun `a service that the user switched off stays off until the user switches it on`() = runTest {
        val shell = Settings("$talkBack:$ours")
        val store = Consents(RecoveryConsent(applied = setOf(Accessibility)))
        val rights = engine(shell, store)
        val p = Phone()
        val repair = AccessibilityRepairEngine(
            { gap -> p.restarts += currentTime to gap; rights.restartAccessibility(gap) }, { store.consent.value }, switchedByUser = rights::accessibilitySwitchedByUser,
        )
        backgroundScope.launch { repair.watch(p.service, p.helper, p.unlocked) }
        runCurrent()
        shell.list = talkBack
        p.lose(enabled = false)
        advanceTimeBy(3_600_000)
        assertEquals(emptyList<Any>(), p.restarts)
        assertFalse(store.consent.value.wants(Accessibility))
        rights.applyPending()
        assertEquals("also not with the next helper", talkBack, shell.list)
        shell.list = "$talkBack:$ours"
        p.back()
        advanceTimeBy(1_000)
        assertTrue(store.consent.value.wants(Accessibility))
        p.lose()
        advanceTimeBy(4_500)
        assertEquals(1, p.restarts.size)
    }

    @Test
    fun `our own restart is not taken for the user`() = runTest {
        val p = Phone()
        val told = ArrayList<Boolean>()
        val repair = AccessibilityRepairEngine({ gap ->
            p.lose(enabled = false); delay(gap); p.lose(enabled = true); delay(200); p.back(); PermissionResult.Done
        }, { RecoveryConsent() }, switchedByUser = { told += it })
        backgroundScope.launch { repair.watch(p.service, p.helper, p.unlocked) }
        runCurrent()
        p.lose()
        advanceTimeBy(30_000)
        assertEquals(emptyList<Boolean>(), told)
        assertTrue(repair.last.value!!.restarted)
    }

    @Test
    fun `old and new repair the same losses at the same moments`() {
        val d = Differences("repair", "switched off by the user stays off", BACK)
        for (seed in 0 until 300) {
            var userOff = false
            fun play(old: Boolean): List<Any?> {
                val seen = ArrayList<Any?>()
                runTest {
                    val r = Random(seed)
                    val p = Phone(MutableStateFlow(A11yObservation(r.nextInt(4) != 0, r.nextBoolean()).let { if (it.connected) it.copy(enabled = true) else it }))
                    val works = r.nextInt(3)
                    val restart: suspend (Long) -> PermissionResult = { gap ->
                        seen += "restart $gap at $currentTime"
                        delay(gap)
                        when (works) { 0 -> PermissionResult.Done.also { p.back() }; 1 -> PermissionResult.Done; else -> PermissionResult.Failed("no") }
                    }
                    val a = AccessibilityRepair(restart, { RecoveryConsent() }, now = { currentTime })
                    val b = AccessibilityRepairEngine(restart, { RecoveryConsent() }, now = { currentTime })
                    backgroundScope.launch { if (old) a.watch(p.service, p.helper, p.unlocked) else b.watch(p.service, p.helper, p.unlocked) }
                    repeat(12) {
                        advanceTimeBy(listOf(0L, 10L, 2_000L, 3_500L, 9_000L, 60_000L)[r.nextInt(6)]); runCurrent()
                        seen += (if (old) a.phase.value else b.phase.value) to (if (old) a.last.value else b.last.value)
                        when (r.nextInt(7)) {
                            0, 1 -> p.lose()
                            2 -> p.back()
                            3 -> if (seed % 3 == 0) { userOff = userOff || p.service.value.enabled; p.lose(enabled = false) }
                            4 -> p.helper.value = if (r.nextBoolean()) BuiltinShellStatus.Running else BuiltinShellStatus.Connecting
                            5 -> p.unlocked.value = r.nextInt(3) != 0
                        }
                    }
                }
                return seen
            }
            val (a, b) = play(true) to play(false)
            d.same("repair", a, b, "seed $seed") { 
                when {
                    userOff -> "switched off by the user stays off"
                    a.zipWithNext().any { (x, y) -> (x as? Pair<*, *>)?.first == RepairPhase.Repairing && y is Pair<*, *> && y.first == RepairPhase.Pending && y.second != null } -> BACK
                    else -> null
                }
            }
        }
        d.check()
    }

    @Test
    fun `whoever waits for the service waits longer only while a repair runs`() = runTest {
        val service = MutableStateFlow<String?>(null)
        val phase = MutableStateFlow(RepairPhase.Idle)
        suspend fun wait() = AccessibilityRepairEngine.awaitService(service, phase, 1_000, 29_000)
        assertEquals(null, wait()); assertEquals(1_000L, currentTime)
        phase.value = RepairPhase.Repairing
        backgroundScope.launch { delay(5_000); service.value = "there" }
        assertEquals("there", wait()); assertEquals(6_000L, currentTime)
        service.value = null
        backgroundScope.launch { delay(3_000); phase.value = RepairPhase.Idle }
        assertEquals(null, wait()); assertEquals(9_000L, currentTime)
        phase.value = RepairPhase.Pending
        assertEquals(null, wait()); assertEquals(38_000L, currentTime)
    }

    // Recovery, wish, wireless switch

    @Test
    fun `the recovery loop waits 0, 2, 4, 8 and 16 seconds and then gives up`() = runTest {
        val tries = ArrayList<Long>()
        val end = RecoveryPolicyEngine.recover({ RecoveryInputs(true, true, BuiltinShellStatus.Failed(com.shlok.ezer.core.device.shell.BuiltinShellFailure.ConnectFailed)) }, { tries += currentTime }, { delay(it) })
        assertEquals(listOf(0L, 2_000L, 6_000L, 14_000L, 30_000L), tries)
        assertEquals(RecoveryOutcome(false, 5, StopReason.OutOfAttempts), end)
        var status: BuiltinShellStatus = BuiltinShellStatus.Connecting
        val after = RecoveryPolicyEngine.recover({ RecoveryInputs(true, null, status) }, { throw AssertionError("not while connecting") }, { delay(it); status = BuiltinShellStatus.Running })
        assertEquals(RecoveryOutcome(true, 1, null), after)
    }

    @Test
    fun `a wish is sent for a new helper and a change, and again after a failed send`() {
        val sent = ArrayList<Pair<String, RestoreWish>>()
        var works = true
        val sender = RestoreWishSenderEngine<String> { to, wish -> sent += to to wish; if (!works) error("gone") else true }
        val (yes, no) = RestoreWish(true, true) to RestoreWish(false, false)
        val (a, b) = "a" to "b"
        sender.update(null, yes); sender.update(a, yes); sender.update(a, yes)
        assertEquals(1, sent.size)
        sender.update(a, no); sender.update(b, no)
        assertEquals(3, sent.size)
        works = false
        sender.update(b, yes); works = true; sender.update(b, yes); sender.update(b, yes)
        assertEquals(5, sent.size)
        sender.update(null, yes); sender.update(b, yes)
        assertEquals(6, sent.size)
    }

    private fun kotlinx.coroutines.test.TestScope.switch(write: () -> Boolean = { true }, read: () -> Boolean? = { true }) =
        WirelessAutoOn({ true }, { true }, read, write, now = { currentTime })

    @Test
    fun `the wireless switch is written three times at most, 10 and 20 seconds apart`() = runTest {
        val s = switch()
        val waits = ArrayList<Long>()
        repeat(3) {
            (s.gate(true) as? AutoOnGate.Wait)?.let { waits += it.ms; delay(it.ms) }
            assertEquals(AutoOnGate.Act, s.gate(true))
            assertTrue(s.turnOn())
        }
        assertEquals(listOf(7_000L, 17_000L), waits)
        assertEquals(AutoOnGate.Skip(AutoOnSkip.Blocked), s.gate(true))
        s.reset()
        assertEquals(AutoOnGate.Act, s.gate(true))
    }

    @Test
    fun `a Wi-Fi that takes the switch back, and a refused write, both block`() = runTest {
        var on = true
        val taken = switch(read = { on })
        backgroundScope.launch { delay(1_100); on = false }
        assertFalse(taken.turnOn())
        assertEquals(1_250L, currentTime)
        assertEquals(AutoOnBlock.NotAllowedHere, taken.blocked.value)
        val refused = switch(write = { throw SecurityException("not granted") })
        assertFalse(refused.turnOn())
        assertEquals(listOf(AutoOnBlock.Refused, "not granted", false), listOf(refused.blocked.value, refused.refusal, refused.writing))
        assertFalse("blocked means no write at all", refused.turnOn())
    }

    @Test
    fun `a phone clock that jumps cannot stretch the wait`() {
        // The default clock is not the wall clock, and even a clock that runs back leaves the plain wait.
        assertEquals(AutoOnGate.Wait(10_000), WirelessAutoOn.decide(true, true, true, null, 1, -86_400_000))
    }

    @Test
    fun `the helper brings the app back three times in ten minutes at most`() {
        val policy = HelperRestorePolicyEngine()
        val wish = RestoreWish(true, false)
        val answers = (0..5).map { policy.decide(wish, false, 1_000_000L + it * 60_000) }
        assertEquals(3, answers.count { it == HelperRestorePolicyEngine.Decision.Restore })
        assertEquals(HelperRestorePolicyEngine.Decision.Restore, policy.decide(wish, false, 1_600_000L))
        assertEquals(HelperRestorePolicyEngine.Decision.AppBack, policy.decide(wish, true, 9_000_000L, forceStopped = true))
        assertEquals(HelperRestorePolicyEngine.Decision.ForceStopped, policy.decide(wish, false, 9_000_000L, forceStopped = true))
    }

    private companion object {
        const val APP = "com.shlok.ezer"
    }
}

private const val BACK = "a service that just came back is not suspected at once"
private const val WISH = "a right the user switched on stays wanted when giving it failed"
private const val PUT_BACK = "our service is put back also when taking it out broke halfway"
private const val STALE = "a right that was switched off has no old failure text"
private const val KEPT = "a right that could not be taken back is not forgotten"
