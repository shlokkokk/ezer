package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.CredentialKind
import com.shlok.ezer.core.device.DeviceAccess
import com.shlok.ezer.core.device.DeviceAccessResult
import com.shlok.ezer.core.device.toJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The whole unlock flow, old against new, on the same pretended phones. */
@OptIn(ExperimentalCoroutinesApi::class)
class UnlockOldNewTest {
    private class Seen(val result: Any?, val sim: LockSim, val again: Any?)

    private fun <T> Random.one(vararg of: T): T = of[nextInt(of.size)]

    private fun Random.sometimes(oneIn: Int) = nextInt(oneIn) == 0

    /** The same seed always sets up the same phone. */
    private fun LockSim.setUp(seed: Int) {
        val r = Random(seed)
        interactive = r.nextBoolean()
        keyguard = !r.sometimes(8)
        secure = !r.sometimes(5)
        locked = keyguard && secure && !r.sometimes(8)
        helperThere = !r.sometimes(25)
        userUnlocked = !r.sometimes(25)
        callMs = r.one(0L, 0L, 20L, 170L, 900L)
        wakeWorks = !r.sometimes(12)
        wakeAfterMs = r.one(0L, 300L, 2_000L)
        opensOnDismiss = !secure || !locked
        dismissFailures = r.one(0, 0, 0, 1, 3, 100)
        pageOpen = r.sometimes(4)
        opener = r.one("dismiss", "lockscreen:true", "lockscreen:false", "swipe", "tap", "none")
        notSent = listOf("wake", "dismiss", "lockscreen:true", "lockscreen:false", "swipe", "tap").filter { r.sometimes(3) }.toSet()
        field = r.one(CredentialKind.Pin, CredentialKind.Pin, CredentialKind.Password, null)
        fieldReadyAt = r.one(0L, 0L, 1_000L, 4_900L, 9_000L)
        probeSilentTimes = r.one(0, 0, 2, 200)
        stored = r.one(CredentialKind.Pin to "2468", CredentialKind.Pin to "2468", CredentialKind.Password to "pass word", CredentialKind.Pin to "12", null)
        secret = r.one("2468", "2468", "9999", "pass word")
        typingFails = r.sometimes(5)
        refusesKeys = r.sometimes(8)
        opensAfterMs = r.one(0L, 200L, 3_000L, 20_000L)
        if (r.sometimes(8)) userUnlocksAt = r.nextLong(0, 8_000)
        if (r.sometimes(10)) screenOffAt = r.nextLong(0, 8_000)
        if (r.sometimes(6)) revokedAt = r.nextLong(0, 9_000)
        if (r.sometimes(4)) breaksAt = setOf(r.nextInt(12), r.nextInt(40))
        if (r.sometimes(8)) cancelsAt = r.nextInt(20)
        enabled = !r.sometimes(20)
        localEnabled = !r.sometimes(20)
        credentialConfigured = !r.sometimes(12)
        attemptBlocked = r.sometimes(10)
        localBlocked = r.sometimes(12)
    }

    private fun run(seed: Int, unlock: suspend (LockSim, TestScope) -> DeviceAccessResult): Seen {
        lateinit var seen: Seen
        runTest {
            val sim = LockSim { currentTime }.apply { setUp(seed) }
            suspend fun once(): Any? = try {
                unlock(sim, this@runTest)
            } catch (e: CancellationException) {
                "cancelled"
            } catch (e: IllegalStateException) {
                "throws ${e.message}"
            }
            val first = once()
            // A second request right after it shows what the first one left behind.
            sim.cancelsAt = -1
            seen = Seen(first, sim, once())
        }
        return seen
    }

    @Test
    fun `old and new unlock the same phones in the same way`() {
        val d = Differences("unlock", "a dismiss that opened a trusted phone is ours", "a break of the phone is no crash", "one failed read does not end the wait", SLOW, SAID_NO, OPEN, OPENED_FIRST)
        var slow = 0
        var slowSame = 0
        for (seed in 0 until 3_000) {
            val local = seed % 3 == 0
            val old = run(seed) { sim, scope ->
                val engine = DeviceAccess(sim, sim, monotonicMillis = { scope.currentTime })
                if (local) engine.unlockLocal(sim::authorized) else engine.unlock(sim::authorized)
            }
            val new = run(seed) { sim, scope ->
                val engine = PhoneAccessEngine(sim, sim, monotonicMillis = { scope.currentTime })
                if (local) engine.unlockLocal(sim::authorized) else engine.unlock(sim::authorized)
            }
            val hadKeyguard = LockSim { 0 }.apply { setUp(seed) }.keyguard
            val steps = { sim: LockSim -> sim.log.filter { it != "probe" } }
            for ((a, b, name) in listOf(Triple(old.result, new.result, "first"), Triple(old.again, new.again, "second"))) {
                // After a first request that ended differently the two phones are in different states.
                if (name == "second" && old.result != new.result) continue
                val o = a as? DeviceAccessResult
                val n = b as? DeviceAccessResult
                d.same(name, a, b, "seed $seed ${new.sim.log}") {
                    when {
                        o == null && a.toString().startsWith("throws") -> "a break of the phone is no crash"
                        old.sim.broke || new.sim.broke -> "one failed read does not end the wait"
                        new.sim.callMs > 0 -> SLOW
                        o?.status == "dismiss_failed" && n?.status == "unlocked" -> if (hadKeyguard) SAID_NO else OPEN
                        o?.status == "disabled" && n?.status == "unlocked" && n.performedUnlock && new.sim.revokedAt < Long.MAX_VALUE -> OPENED_FIRST
                        o != null && n != null && o == n.copy(performedUnlock = false) && n.status == "unlocked" ->
                            if (new.sim.opensOnDismiss && "dismiss" in new.sim.log) "a dismiss that opened a trusted phone is ours" else null
                        else -> null
                    }
                }
                if (o != null && o == n) assertEquals(o.toJson(), n.toAccessJson())
            }
            if (!old.result.toString().startsWith("throws") && !old.again.toString().startsWith("throws")) {
                d.same("steps", steps(old.sim), steps(new.sim), "seed $seed revoked=${new.sim.revokedAt} byHand=${new.sim.userUnlocksAt} off=${new.sim.screenOffAt} ${old.result} ${old.again} ${new.again}") {
                    when {
                        old.sim.broke || new.sim.broke -> "one failed read does not end the wait"
                        new.sim.callMs > 0 -> SLOW
                        !hadKeyguard || new.sim.userUnlocksAt < Long.MAX_VALUE -> OPEN
                        new.sim.opensOnDismiss && "dismiss" in new.sim.log -> SAID_NO
                        else -> null
                    }
                }
            }
            if (new.sim.callMs > 0 && !old.sim.broke && !new.sim.broke) {
                slow++
                val ends = (old.result as? DeviceAccessResult)?.status to (new.result as? DeviceAccessResult)?.status
                if (ends.first == ends.second || ends == "dismiss_failed" to "unlocked") slowSame++
            }
            assertTrue("seed $seed: wiped", new.sim.allWiped)
            assertTrue("seed $seed: typed ${new.sim.typed}", new.sim.log.none { it == "reserved=false" })
        }
        d.check()
        assertTrue("slow phones end the same way: $slowSame of $slow", slowSame >= slow * 97 / 100)
    }

    @Test
    fun `old and new wake and read the same phones in the same way`() {
        val d = Differences("wake", "one failed read does not end the wait", SLOW)
        val why = { a: Seen, b: Seen -> { "one failed read does not end the wait".takeIf { a.sim.broke || b.sim.broke } ?: SLOW.takeIf { b.sim.callMs > 0 } } }
        for (seed in 0 until 600) {
            val old = run(seed) { sim, scope -> DeviceAccess(sim, sim, monotonicMillis = { scope.currentTime }).run { if (seed % 2 == 0) wake() else state() } }
            val new = run(seed) { sim, scope -> PhoneAccessEngine(sim, sim, monotonicMillis = { scope.currentTime }).run { if (seed % 2 == 0) wake() else state() } }
            d.same("result", old.result, new.result, "seed $seed", why(old, new))
            d.same("again", old.again, new.again, "seed $seed", why(old, new))
            d.same("steps", old.sim.log, new.sim.log, "seed $seed", why(old, new))
        }
        d.check()
    }

    private companion object {
        /** Each question to a slow phone takes time, and the new engine asks for the state at other places. */
        const val SLOW = "a slow phone is asked at slightly other moments"
        const val SAID_NO = "a dismiss that says no but opened the phone is an unlock"
        const val OPENED_FIRST = "a permission that goes after the phone opened does not hide the unlock"
        const val OPEN = "a phone without a lock screen needs no dismiss"
    }
}
