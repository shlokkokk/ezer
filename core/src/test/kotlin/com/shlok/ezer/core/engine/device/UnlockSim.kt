package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.CredentialKind
import com.shlok.ezer.core.device.CredentialProbe
import com.shlok.ezer.core.device.DeviceAccessPort
import com.shlok.ezer.core.device.DeviceAccessStore
import com.shlok.ezer.core.device.DeviceCredential
import com.shlok.ezer.core.device.DeviceState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * A pretended lock screen in virtual time. Its behaviour is fixed by plain values, so an old and a new engine meet the
 * very same phone. Every call takes [callMs], may break at the call number in [breaksAt], and is written down.
 */
class LockSim(private val now: () -> Long) : DeviceAccessPort, DeviceAccessStore {
    var interactive = true
    var keyguard = true
    var locked = true
    var secure = true
    var helperThere = true
    var userUnlocked = true
    var callMs = 0L

    var wakeWorks = true
    var wakeAfterMs = 0L
    var opensOnDismiss = false
    var dismissFailures = 0
    var pageOpen = false
    /** Which call opens the page with the entry field. */
    var opener = "none"
    /** Calls that report "not sent". */
    var notSent = emptySet<String>()
    var field: CredentialKind? = CredentialKind.Pin
    var fieldReadyAt = 0L
    var probeSilentTimes = 0
    var secret = "2468"
    var typingFails = false
    var refusesKeys = false
    var opensAfterMs = 200L
    /** At this time the user unlocks the phone by hand, or the screen goes off. */
    var userUnlocksAt = Long.MAX_VALUE
    var screenOffAt = Long.MAX_VALUE
    var revokedAt = Long.MAX_VALUE
    var breaksAt = emptySet<Int>()
    var cancelsAt = -1
    /** A break or a cancel was really met. */
    var broke = false
    var calls = 0

    override var enabled = true
    override var localEnabled = true
    override var credentialConfigured = true
    override var attemptBlocked = false
    var localBlocked = false
    var stored: Pair<CredentialKind, String>? = CredentialKind.Pin to "2468"
    var storeBreaks = emptySet<String>()

    val log = ArrayList<String>()
    val handedOut = ArrayList<DeviceCredential>()
    val typed = ArrayList<String>()
    private var reserved = false
    private var typedAt = Long.MAX_VALUE
    private var wokenAt = Long.MAX_VALUE

    fun authorized(): Boolean = now() < revokedAt

    private suspend fun call(name: String) {
        if (name != "state") log += name
        val number = calls++
        delay(callMs)
        if (number == cancelsAt) broke = true
        if (number == cancelsAt) throw CancellationException("cancelled at $name")
        if (number in breaksAt) broke = true
        if (number in breaksAt) throw IllegalStateException("$name breaks")
    }

    private fun live(): DeviceState {
        val opened = now() >= userUnlocksAt || typedAt != Long.MAX_VALUE && now() >= typedAt + opensAfterMs
        if (opened) open()
        if (wokenAt != Long.MAX_VALUE && now() >= wokenAt + wakeAfterMs) interactive = true
        if (now() >= screenOffAt) interactive = false
        return DeviceState(interactive, keyguard, locked, secure, helperThere, userUnlocked)
    }

    private fun open() {
        keyguard = false
        locked = false
        interactive = true
    }

    override suspend fun state(): DeviceState {
        call("state")
        return live()
    }

    override suspend fun wake(): Boolean {
        call("wake")
        if (wakeWorks) wokenAt = now()
        return "wake" !in notSent
    }

    private suspend fun step(name: String): Boolean {
        call(name)
        if (name in notSent) return false
        if (opener == name) pageOpen = true
        return true
    }

    override suspend fun dismiss(): Boolean {
        call("dismiss")
        if (dismissFailures-- > 0) return false
        if (opensOnDismiss) open()
        if (opener == "dismiss") pageOpen = true
        return "dismiss" !in notSent
    }

    override suspend fun revealCredentialFromLockscreen(afterWake: Boolean, authorized: () -> Boolean) = step("lockscreen:$afterWake")
    override suspend fun revealCredential() = step("swipe")
    override suspend fun revealCredentialFallback() = step("tap")

    override suspend fun credentialShowing(): Boolean {
        call("showing")
        return pageOpen
    }

    override suspend fun probeCredential(kind: CredentialKind): CredentialProbe? {
        call("probe")
        if (probeSilentTimes-- > 0) return null
        val seen = field.takeIf { pageOpen && now() >= fieldReadyAt }
        return CredentialProbe(seen == kind, seen, listOf("field=$seen", "page=$pageOpen"))
    }

    override suspend fun enter(credential: DeviceCredential): Boolean {
        val value = String(credential.value)
        typed += value
        log += "reserved=$reserved"
        call("enter")
        if (value == secret && !refusesKeys) typedAt = now()
        return !typingFails && !refusesKeys
    }

    override suspend fun keysRefused(): Boolean {
        call("keysRefused")
        return refusesKeys
    }

    private fun storeCall(name: String) {
        log += name
        if (name in storeBreaks) throw IllegalStateException("$name breaks")
    }

    override fun credential(): DeviceCredential? {
        storeCall("credential")
        return stored?.let { (kind, value) -> DeviceCredential(kind, value.toCharArray(), "r").also(handedOut::add) }
    }

    override fun beginAttempt(credential: DeviceCredential): Boolean {
        storeCall("begin")
        if (attemptBlocked) return false
        attemptBlocked = true
        reserved = true
        return true
    }

    override fun beginLocalAttempt(): Boolean {
        storeCall("beginLocal")
        if (localBlocked) return false
        localBlocked = true
        reserved = true
        return true
    }

    override fun completeAttempt(credential: DeviceCredential) {
        storeCall("complete")
        attemptBlocked = false
        localBlocked = false
    }

    override fun releaseAttempt(local: Boolean) {
        storeCall("release:$local")
        if (local) localBlocked = false else attemptBlocked = false
    }

    val allWiped: Boolean get() = handedOut.all { c -> c.value.all { it == '\u0000' } }
}
