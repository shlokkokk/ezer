package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.shell.HelperHandoff.CallerClass
import com.shlok.ezer.core.device.shell.HelperHandoff.HELPER_CLASS
import com.shlok.ezer.core.device.shell.HelperHandoff.ROOT_UID
import com.shlok.ezer.core.device.shell.HelperHandoff.Reject
import com.shlok.ezer.core.device.shell.HelperHandoff.SHELL_UID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.security.MessageDigest

/** How the helper is started and how the app makes sure that it really is our helper. */
object HandoffProtocol {
    private const val USERS_APART = 100_000
    private val APP_UIDS = 10_000..19_999

    fun authority(packageName: String): String = "$packageName.helper"

    fun processName(packageName: String): String = "$packageName:helper"

    fun mustDropRoot(uid: Int): Boolean = uid == ROOT_UID

    /** The start of the helper as separate words. The nonce is never among them, other apps can read command lines. */
    fun helperArgs(packageName: String, appUid: Int, certPin: String): List<String> = listOf(
        "setsid", "app_process", "/system/bin", "--nice-name=${processName(packageName)}",
        HELPER_CLASS, packageName, appUid.toString(), certPin,
    )

    /**
     * The same for a shell. The first line of the input is the nonce, then it holds the connection until we close it.
     * This text is fixed: phones run it across app updates.
     */
    fun command(apkPath: String, packageName: String, appUid: Int, certPin: String): String {
        val q = CommandQuoting::quote
        val start = "CLASSPATH=${q(apkPath)} setsid app_process /system/bin --nice-name=${q(processName(packageName))} " +
            "$HELPER_CLASS ${q(packageName)} $appUid ${q(certPin)}"
        return "read n; (echo \"\$n\" | $start >/dev/null 2>&1 &); read _"
    }

    /** Prints the uid first, so we know who `su` made us before the nonce goes out. */
    fun rootCommand(apkPath: String, packageName: String, appUid: Int, certPin: String): String =
        "id -u; " + command(apkPath, packageName, appUid, certPin)

    fun stdinLine(nonce: String): ByteArray = "$nonce\n".toByteArray()

    /** What the user types on a computer. */
    fun usbCommand(scriptPath: String): String =
        "adb tcpip 5555; sleep 3; adb wait-for-device; " + usbScriptCommand(scriptPath)

    fun usbScriptCommand(scriptPath: String): String {
        val shared = "/storage/emulated/0/"
        return "adb shell sh " + if (scriptPath.startsWith(shared)) "/sdcard/" + scriptPath.removePrefix(shared) else scriptPath
    }

    fun usbScript(
        apkPath: String,
        packageName: String,
        appUid: Int,
        certPin: String,
        nonce: String,
        scriptPath: String,
    ): String {
        val again = CommandQuoting.quote("Ezer was updated. Open Ezer on the phone, then run this again: ${usbScriptCommand(scriptPath)}")
        val wrongUser = CommandQuoting.quote("Run this from a computer: ${usbScriptCommand(scriptPath)}")
        return listOf(
            "#!/system/bin/sh",
            "[ \"\$(id -u)\" = $SHELL_UID ] || { echo $wrongUser >&2; exit 1; }",
            "[ -f ${CommandQuoting.quote(apkPath)} ] || { echo $again >&2; exit 1; }",
            "printf '%s\\n' ${CommandQuoting.quote(nonce)} | { ${command(apkPath, packageName, appUid, certPin)}; }",
            "echo 'Ezer is starting. You can unplug the phone.'",
        ).joinToString("\n", postfix = "\n")
    }

    /** Stands in the file while a helper is connected, so that no usable nonce lies around. */
    fun usbStub(packageName: String, scriptPath: String): String {
        val text = "Ezer is already connected. If it is not, open $packageName and run this again: ${usbScriptCommand(scriptPath)}"
        return "#!/system/bin/sh\necho ${CommandQuoting.quote(text)}\n"
    }

    fun usbFile(
        connected: Boolean,
        apkPath: String,
        packageName: String,
        appUid: Int,
        certPin: () -> String,
        nonce: () -> String,
        scriptPath: String,
    ): String =
        if (connected) usbStub(packageName, scriptPath)
        else usbScript(apkPath, packageName, appUid, certPin(), nonce(), scriptPath)

    /** Emits "connected" each time the file has to be written: the helper came or went, or the nonces were cleared. */
    fun usbScriptWrites(helper: Flow<Any?>, resets: Flow<Int>): Flow<Boolean> =
        combine(helper, resets) { now, _ -> now != null }

    fun certPin(certs: List<ByteArray>?): String? {
        if (certs.isNullOrEmpty()) return null
        return certs.map { hex(MessageDigest.getInstance("SHA-256").digest(it)) }.sorted().joinToString(",")
    }

    fun callerClass(uid: Int): CallerClass = when {
        uid == ROOT_UID -> CallerClass.Root
        uid == SHELL_UID -> CallerClass.Shell
        uid < 0 -> CallerClass.Other
        uid % USERS_APART == SHELL_UID -> CallerClass.ShellOtherUser
        uid % USERS_APART in APP_UIDS -> CallerClass.OrdinaryApp
        else -> CallerClass.Other
    }

    /** Everything but the nonce. Null means the caller is our helper of this very APK. */
    fun check(
        callingUid: Int,
        callingPid: Int,
        reportedUid: Int,
        reportedPid: Int,
        helperApk: String?,
        appApk: String,
        hasBinder: Boolean,
    ): Reject? = when {
        callingUid != SHELL_UID -> Reject.NotShell
        callingUid != reportedUid || callingPid != reportedPid -> Reject.IdMismatch
        helperApk != appApk -> Reject.StaleApk
        !hasBinder -> Reject.NoBinder
        else -> null
    }

    internal fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
}

/** Why the last hand-off was refused. Names the kind of caller, never its number. */
class HandoffDiag {
    @Volatile var lastRejection: String? = null
        private set

    fun launchStarted() = clear()

    fun clear() {
        lastRejection = null
    }

    fun reject(why: Reject, callingUid: Int) {
        val caller = HandoffProtocol.callerClass(callingUid)
        lastRejection = if (why == Reject.NotShell) "$why(caller=$caller)" else why.name
    }
}
