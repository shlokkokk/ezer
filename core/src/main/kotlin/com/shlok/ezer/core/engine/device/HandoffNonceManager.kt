package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.shell.NonceSlots
import com.shlok.ezer.core.device.shell.NonceStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The secrets a helper proves itself with: one for a start by us, one in the USB file, one to come back with. Using any
 * of them ends all three. [clock] counts since boot, [wallClock] survives a reboot.
 */
class HandoffNonceManager(
    private val store: NonceStore,
    private val clock: () -> Long,
    private val wallClock: () -> Long = clock,
    private val random: () -> String = ::randomHexNonce,
) {
    private val _resets = MutableStateFlow(0)
    val resets: StateFlow<Int> = _resets.asStateFlow()

    @Synchronized
    fun issueLaunch(): String = random().also { store.save(store.load().copy(launch = it, launchAt = clock())) }

    /** The same one for half its life, so that a command the user is about to run stays good. */
    @Synchronized
    fun usbNonce(): String {
        val slots = store.load()
        val now = wallClock()
        slots.usb?.takeIf { fresh(slots.usbAt, now, USB_TTL_MS / 2) }?.let { return it }
        return random().also { store.save(slots.copy(usb = it, usbAt = now)) }
    }

    @Synchronized
    fun matches(nonce: String?): Boolean = !nonce.isNullOrEmpty() && known(store.load(), nonce)

    /** Uses up [nonce] and gives the one to come back with, or null when it is not good. */
    @Synchronized
    fun accept(nonce: String?): String? {
        if (!matches(nonce)) return null
        return random().also { store.save(NonceSlots(resume = it)) }
    }

    @Synchronized
    fun clear() {
        store.save(NonceSlots())
        _resets.value++
    }

    private fun known(slots: NonceSlots, nonce: String): Boolean {
        val open = listOf(
            slots.resume,
            slots.launch.takeIf { fresh(slots.launchAt, clock(), LAUNCH_TTL_MS) },
            slots.usb.takeIf { fresh(slots.usbAt, wallClock(), USB_TTL_MS) },
        )
        // No early end: the time must not tell which one was close.
        return open.count { !it.isNullOrEmpty() && MessageDigest.isEqual(it.toByteArray(), nonce.toByteArray()) } > 0
    }

    /** A start in the future means that the phone was restarted or its clock set back. */
    private fun fresh(since: Long, now: Long, ttlMs: Long): Boolean = now >= since && now - since <= ttlMs

    companion object {
        const val LAUNCH_TTL_MS = 30_000L
        const val USB_TTL_MS = 24 * 60 * 60_000L

        fun randomHexNonce(): String = HandoffProtocol.hex(ByteArray(32).also(SecureRandom()::nextBytes))
    }
}
