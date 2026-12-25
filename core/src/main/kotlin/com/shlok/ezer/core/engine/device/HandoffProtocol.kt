package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.shell.HelperHandoff
import com.shlok.ezer.core.device.shell.NonceSlots
import com.shlok.ezer.core.device.shell.NonceStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Shell helper hand-off protocol: command formatting, certificate pinning, caller verification, and nonce lifecycle.
 */
object HandoffProtocol {
    const val SHELL_UID = HelperHandoff.SHELL_UID
    const val ROOT_UID = HelperHandoff.ROOT_UID
    const val METHOD_ATTACH = HelperHandoff.METHOD_ATTACH
    const val HELPER_CLASS = HelperHandoff.HELPER_CLASS
    const val USB_SCRIPT = HelperHandoff.USB_SCRIPT

    fun authority(packageName: String): String = "$packageName.helper"

    fun processName(packageName: String): String = "$packageName:helper"

    fun mustDropRoot(uid: Int): Boolean = uid == ROOT_UID

    fun helperArgs(packageName: String, appUid: Int, certPin: String): List<String> = listOf(
        HELPER_CLASS,
        packageName,
        appUid.toString(),
        certPin,
    )

    fun command(apkPath: String, packageName: String, appUid: Int, certPin: String): String {
        val args = helperArgs(packageName, appUid, certPin).joinToString(" ") { CommandQuoting.quote(it) }
        return "CLASSPATH=${CommandQuoting.quote(apkPath)} app_process /system/bin --nice-name=${CommandQuoting.quote(processName(packageName))} $args"
    }

    fun stdinLine(nonce: String): ByteArray = "$nonce\n".toByteArray(StandardCharsets.UTF_8)

    fun rootCommand(apkPath: String, packageName: String, appUid: Int, certPin: String): String =
        command(apkPath, packageName, appUid, certPin)

    fun usbCommand(scriptPath: String): String =
        "adb shell sh ${CommandQuoting.quote(scriptPath)}"

    fun usbScriptCommand(scriptPath: String): String =
        "sh ${CommandQuoting.quote(scriptPath)}"

    fun usbScript(
        apkPath: String,
        packageName: String,
        appUid: Int,
        certPin: String,
        nonce: String,
        scriptPath: String,
    ): String {
        val cmd = command(apkPath, packageName, appUid, certPin)
        return buildString {
            append("#!/system/bin/sh\n")
            append("printf '%s\\n' ").append(CommandQuoting.quote(nonce)).append(" | ").append(cmd).append(" &\n")
        }
    }

    fun usbStub(packageName: String, scriptPath: String): String = buildString {
        append("#!/system/bin/sh\n")
        append("echo '").append(packageName).append(": open the app to refresh ").append(scriptPath).append("' >&2\n")
        append("exit 1\n")
    }

    fun usbFile(
        connected: Boolean,
        apkPath: String,
        packageName: String,
        appUid: Int,
        certPin: () -> String,
        nonce: () -> String,
        scriptPath: String,
    ): String = if (connected) {
        usbStub(packageName, scriptPath)
    } else {
        usbScript(apkPath, packageName, appUid, certPin(), nonce(), scriptPath)
    }

    fun usbScriptWrites(helper: Flow<Any?>, resets: Flow<Int>): Flow<Boolean> =
        combine(helper, resets) { h, _ -> h == null }.distinctUntilChanged()

    fun certPin(certs: List<ByteArray>?): String? {
        if (certs.isNullOrEmpty()) return null
        val digest = MessageDigest.getInstance("SHA-256").digest(certs.first())
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun callerClass(uid: Int): HelperHandoff.CallerClass = when {
        uid == ROOT_UID -> HelperHandoff.CallerClass.Root
        uid == SHELL_UID -> HelperHandoff.CallerClass.Shell
        uid > 0 && uid % 100_000 == SHELL_UID -> HelperHandoff.CallerClass.ShellOtherUser
        uid >= 10_000 -> HelperHandoff.CallerClass.OrdinaryApp
        else -> HelperHandoff.CallerClass.Other
    }

    fun check(
        callingUid: Int,
        callingPid: Int,
        reportedUid: Int,
        reportedPid: Int,
        helperApk: String?,
        appApk: String,
        hasBinder: Boolean,
    ): HelperHandoff.Reject? {
        if (callingUid != SHELL_UID) return HelperHandoff.Reject.NotShell
        if (reportedUid != callingUid || reportedPid != callingPid) return HelperHandoff.Reject.IdMismatch
        if (helperApk.isNullOrBlank() || helperApk != appApk) return HelperHandoff.Reject.StaleApk
        if (!hasBinder) return HelperHandoff.Reject.NoBinder
        return null
    }
}

/** Records hand-off rejections without exposing raw UIDs or nonces. */
class HandoffDiag {
    @Volatile
    var lastRejection: String? = null
        private set

    fun launchStarted() {
        lastRejection = null
    }

    fun clear() {
        lastRejection = null
    }

    fun reject(why: HelperHandoff.Reject, callingUid: Int) {
        val kind = HandoffProtocol.callerClass(callingUid).name
        lastRejection = "${why.name}($kind)"
    }
}

/**
 * Thread-safe manager for launch (monotonic 30s), USB (wall-clock 24h), and resume nonces.
 */
class HandoffNonceManager(
    private val store: NonceStore,
    private val clock: () -> Long,
    private val wallClock: () -> Long = clock,
    private val random: () -> String = ::randomHexNonce,
) {
    private val lock = Any()
    private val _resets = MutableStateFlow(0)
    val resets: StateFlow<Int> = _resets.asStateFlow()

    fun issueLaunch(): String = synchronized(lock) {
        val slots = store.load()
        val n = random()
        store.save(slots.copy(launch = n, launchAt = clock()))
        n
    }

    fun usbNonce(): String = synchronized(lock) {
        val now = wallClock()
        val slots = store.load()
        val valid = slots.usb != null && slots.usbAt <= now && (now - slots.usbAt) < USB_TTL_MS
        if (valid) return slots.usb!!
        val n = random()
        store.save(slots.copy(usb = n, usbAt = now))
        n
    }

    fun matches(nonce: String?): Boolean = synchronized(lock) {
        if (nonce.isNullOrBlank()) return false
        val slots = store.load()
        if (slots.resume != null && constantTimeEquals(slots.resume, nonce)) return true
        val monoNow = clock()
        if (slots.launch != null && slots.launchAt <= monoNow && (monoNow - slots.launchAt) < LAUNCH_TTL_MS && constantTimeEquals(slots.launch, nonce)) {
            return true
        }
        val wallNow = wallClock()
        if (slots.usb != null && slots.usbAt <= wallNow && (wallNow - slots.usbAt) < USB_TTL_MS && constantTimeEquals(slots.usb, nonce)) {
            return true
        }
        false
    }

    fun accept(nonce: String?): String? = synchronized(lock) {
        if (nonce.isNullOrBlank()) return null
        val slots = store.load()
        val monoNow = clock()
        val wallNow = wallClock()

        val resumeMatch = slots.resume != null && constantTimeEquals(slots.resume, nonce)
        val launchMatch = slots.launch != null && slots.launchAt <= monoNow && (monoNow - slots.launchAt) < LAUNCH_TTL_MS && constantTimeEquals(slots.launch, nonce)
        val usbMatch = slots.usb != null && slots.usbAt <= wallNow && (wallNow - slots.usbAt) < USB_TTL_MS && constantTimeEquals(slots.usb, nonce)

        if (!resumeMatch && !launchMatch && !usbMatch) return null

        val next = random()
        val updated = slots.copy(
            resume = next,
            launch = if (launchMatch) null else slots.launch,
            launchAt = if (launchMatch) 0L else slots.launchAt,
            usb = if (usbMatch) null else slots.usb,
            usbAt = if (usbMatch) 0L else slots.usbAt,
        )
        store.save(updated)
        if (usbMatch) _resets.value++
        next
    }

    fun clear() = synchronized(lock) {
        store.save(NonceSlots())
        _resets.value++
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        val ab = a.toByteArray(StandardCharsets.UTF_8)
        val bb = b.toByteArray(StandardCharsets.UTF_8)
        return MessageDigest.isEqual(ab, bb)
    }

    companion object {
        const val LAUNCH_TTL_MS = 30_000L
        const val USB_TTL_MS = 24 * 60 * 60 * 1000L

        fun randomHexNonce(): String {
            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
