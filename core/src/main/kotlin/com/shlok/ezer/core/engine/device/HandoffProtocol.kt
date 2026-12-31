package com.shlok.ezer.core.engine.device

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.security.MessageDigest

/** How the helper is started and how the app makes sure that it really is our helper. */
object HandoffProtocol {
    const val ROOT_UID = 0
    const val SHELL_UID = 2000

    /** What the start commands on phones name. Never rename it. */
    const val HELPER_CLASS = "com.shlok.ezer.shell.HelperMain"
    const val USB_SCRIPT = "usb-start.sh"

    /** The call of the helper to the app and its answer. A helper of an older app speaks it too, so these names stay. */
    const val METHOD_ATTACH = "attach"
    const val KEY_NONCE = "nonce"
    const val KEY_BINDER = "binder"
    const val KEY_UID = "uid"
    const val KEY_PID = "pid"
    const val KEY_APK = "apk"
    const val KEY_RESTORED_AT = "restoredAt"
    const val KEY_RESTORES = "restores"
    const val KEY_GAVE_UP_AT = "restoreGaveUpAt"
    const val KEY_ACCEPTED = "accepted"
    const val KEY_NEXT = "next"
    const val KEY_TOKEN = "token"
    const val KEY_REASON = "reason"

    enum class CallerClass { Root, Shell, ShellOtherUser, OrdinaryApp, Other }

    enum class Reject {
        NotShell,
        IdMismatch,

        /** A helper started from the APK of before an update. */
        StaleApk,
        NoBinder,
        BadNonce,

        /** The binder it handed over lives in another process than the caller. */
        BinderElsewhere,
    }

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
        return "read n; (echo \"\$n\" | ${start("", apkPath, packageName, appUid, certPin)} >/dev/null 2>&1 &); read _"
    }

    private fun start(shield: String, apkPath: String, packageName: String, appUid: Int, certPin: String): String {
        val q = CommandQuoting::quote
        return "CLASSPATH=${q(apkPath)} ${shield}setsid app_process /system/bin --nice-name=${q(processName(packageName))} " +
            "$HELPER_CLASS ${q(packageName)} $appUid ${q(certPin)}"
    }

    /** Prints the uid first, so we know who `su` made us before the nonce goes out. */
    fun rootCommand(apkPath: String, packageName: String, appUid: Int, certPin: String): String =
        "id -u; " + command(apkPath, packageName, appUid, certPin)

    fun stdinLine(nonce: String): ByteArray = "$nonce\n".toByteArray()

    /** What the user types on a computer. */
    fun usbCommand(scriptPath: String): String =
        "adb tcpip ${AdbPortFinder.TCPIP_PORT}; sleep 3; adb wait-for-device; " + usbScriptCommand(scriptPath)

    fun usbScriptCommand(scriptPath: String): String {
        val shared = "/storage/emulated/0/"
        return "adb shell sh " + if (scriptPath.startsWith(shared)) "/sdcard/" + scriptPath.removePrefix(shared) else scriptPath
    }

    /** The computer's shell ends with a hang-up when the cable goes, so here the helper is also shielded from that. */
    fun usbScript(
        apkPath: String,
        packageName: String,
        appUid: Int,
        certPin: String,
        nonce: String,
        scriptPath: String,
    ): String {
        val again = usbCommand(scriptPath)
        val updated = "Ezer was updated or reinstalled. Open Ezer once, then run this again: $again"
        return script(
            stopUnless("[ \"\$(id -u)\" = $SHELL_UID ]", "Run this from a computer over USB: $again"),
            stopUnless("[ -f ${CommandQuoting.quote(apkPath)} ]", updated),
            "(printf '%s\\n' ${CommandQuoting.quote(nonce)} | ${start("nohup ", apkPath, packageName, appUid, certPin)} >/dev/null 2>&1 &)",
            "sleep 2",
            stopUnless(helperRuns(packageName), "Ezer helper did not start. Open Ezer once, then run this again: $again"),
            say("Ezer helper is starting. Open Ezer to see that phone control is ready."),
            say("On most phones it keeps running without the cable. After a restart of the phone, or if phone control stopped, plug in and run this again."),
        )
    }

    /** Stands in the file while a helper is connected, so that no usable nonce lies around. */
    fun usbStub(packageName: String, scriptPath: String): String = script(
        stopUnless(helperRuns(packageName), "Ezer helper is not running. Open Ezer once, then run this again: ${usbCommand(scriptPath)}"),
        say("Ezer helper is already running. Nothing to do."),
    )

    private fun script(vararg lines: String) = (listOf("#!/system/bin/sh") + lines).joinToString("\n", postfix = "\n")

    private fun say(text: String) = "echo ${CommandQuoting.quote(text)}"

    private fun stopUnless(test: String, text: String) = "$test || { ${say(text)}; exit 1; }"

    private fun helperRuns(packageName: String) = "pidof ${CommandQuoting.quote(processName(packageName))} >/dev/null 2>&1"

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

    fun reject(why: HandoffProtocol.Reject, callingUid: Int) {
        val caller = HandoffProtocol.callerClass(callingUid)
        lastRejection = if (why == HandoffProtocol.Reject.NotShell) "$why(caller=$caller)" else why.name
    }
}
