package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.BuiltinShellFix
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.PairingAttempt
import com.shlok.ezer.core.device.shell.PairingScreenReading
import com.shlok.ezer.core.device.shell.RootGrant
import com.shlok.ezer.core.device.shell.RootStart
import com.shlok.ezer.core.device.shell.SuAnswer

/** What a person or the pairing window gives as code and port. Digits of every script count. */
object PairingCodeParser {
    const val LENGTH = 6
    private const val DASHES = "-\uFF0D\u2010\u2011\u2013\u2014"

    fun normalize(input: String): String? = input
        .filterNot { isBlank(it) || it in DASHES }
        .takeIf { it.length == LENGTH && it.all(Char::isDigit) }
        ?.map { it.digitToInt() }?.joinToString("")

    fun port(input: String): Int? = input.trim().toIntOrNull()?.takeIf { it in 1..65_535 }

    internal fun isBlank(c: Char) = c.isWhitespace()
}

/** Reads the system's pairing window. Anything that could be two answers is none. */
object PairingScreenParser {
    /** Nothing may stand next to the address that could make it a part of something longer. */
    private const val ALONE = """(?<![\w.:])"""
    private const val PORT = """:(\d{1,5})(?![\w.:])"""
    private val IPV4 = Regex("""$ALONE(\d{1,3}(?:\.\d{1,3}){3})$PORT""")
    private val IPV6 = Regex("""$ALONE\[[0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*(?:%[\w.-]+)?]$PORT""")

    fun read(texts: List<String>): PairingScreenReading {
        val codes = texts.mapNotNull(::code).toSet()
        val ports = texts.flatMap(::ports).toSet()
        return PairingScreenReading(codes.singleOrNull(), ports.singleOrNull())
    }

    /** Six digits and spaces only. A dash is no code here: the window never shows one, a date or phone number does. */
    private fun code(text: String): String? =
        text.takeIf { t -> t.all { it.isDigit() || PairingCodeParser.isBlank(it) } }?.let(PairingCodeParser::normalize)

    private fun ports(text: String): List<Int> =
        (IPV4.findAll(text).filter { found -> found.groupValues[1].split('.').all { it.toInt() <= 255 } } + IPV6.findAll(text))
            .mapNotNull { PairingCodeParser.port(it.groupValues.last()) }.toList()

    fun attempt(
        reading: PairingScreenReading,
        portFound: Boolean,
        status: BuiltinShellStatus,
        tried: Set<String>,
    ): PairingAttempt? {
        val code = reading.code
        val portKnown = portFound || reading.port != null
        return if (code != null && code !in tried && portKnown && pairingHelps(status)) PairingAttempt(code, reading.port) else null
    }

    private fun pairingHelps(status: BuiltinShellStatus): Boolean = when (status) {
        BuiltinShellStatus.NotPaired, BuiltinShellStatus.WirelessDebuggingOff -> true
        is BuiltinShellStatus.Failed -> status.reason.duringPairing || status.fix == BuiltinShellFix.RePair
        else -> false
    }
}

/** Finds `su` and reads what it answers. */
object SuProbeHelper {
    val DIRS = listOf(
        "/system/bin", "/system/xbin", "/sbin", "/su/bin", "/system/sbin", "/vendor/bin", "/odm/bin", "/debug_ramdisk",
    )
    private val NAMED_UID = Regex("""uid=(\d+)""")

    fun find(path: String?, exists: (String) -> Boolean): String? =
        (path.orEmpty().split(':').map { it.trimEnd('/') }.filter { it.startsWith("/") } + DIRS)
            .distinct().map { "$it/su" }.firstOrNull(exists)

    fun uid(output: String): Int? {
        val named = NAMED_UID.find(output)?.groupValues?.get(1)
        return named?.toIntOrNull() ?: output.lines().map { it.trim() }.firstOrNull { l -> l.isNotEmpty() && l.all { it in '0'..'9' } }?.toIntOrNull()
    }

    fun answer(output: String, timedOut: Boolean, expectUid: Int): SuAnswer = when (uid(output)) {
        expectUid -> SuAnswer.Granted
        null -> if (timedOut) SuAnswer.NoAnswer else SuAnswer.Denied
        else -> SuAnswer.WrongUid
    }

    fun rootArgs(su: String, command: String): List<String> = listOf(su, "-c", command)

    fun shellArgs(su: String, command: String): List<String> = listOf(su, "2000", "-c", command)

    /** Without an answer on record root stays off: asking must be the user's doing. */
    fun rootStartOf(enabled: Boolean, suPresent: Boolean, last: SuAnswer?): RootStart = when {
        !enabled || last == null -> RootStart.Off
        !suPresent -> RootStart.Gone
        else -> when (last) {
            SuAnswer.Granted -> RootStart.Ready
            SuAnswer.Denied -> RootStart.Denied
            SuAnswer.NoAnswer -> RootStart.NoAnswer
            SuAnswer.WrongUid -> RootStart.NoShellUid
        }
    }

    fun failureOf(start: RootStart): BuiltinShellFailure? = when (start) {
        RootStart.Gone -> BuiltinShellFailure.RootUnavailable
        RootStart.Denied -> BuiltinShellFailure.RootDenied
        RootStart.NoAnswer -> BuiltinShellFailure.RootNoAnswer
        RootStart.NoShellUid -> BuiltinShellFailure.RootNoShellUid
        RootStart.Off, RootStart.Ready -> null
    }

    fun rootGrantOf(answer: SuAnswer?): RootGrant = when (answer) {
        null -> RootGrant.Unknown
        SuAnswer.Granted -> RootGrant.Granted
        SuAnswer.Denied -> RootGrant.Denied
        SuAnswer.NoAnswer -> RootGrant.NoAnswer
        SuAnswer.WrongUid -> RootGrant.NoShellUid
    }
}

/** Diagnostics text for the key injection number that the helper reports. */
object KeyInjectionDiag {
    /** Part of the helper's answers, also of an older helper. */
    const val UNKNOWN = 0
    const val OK = 1
    const val DENIED = 2
    const val NOT_GRANTED = 3

    fun diagnostics(state: Int?): String = when (state) {
        null -> "unknown (helper not connected)"
        OK -> "ok"
        DENIED -> "DENIED by Android (helper lacks INJECT_EVENTS; a Developer options security switch is off)"
        NOT_GRANTED -> "not tried yet; helper lacks INJECT_EVENTS (key presses will likely be refused)"
        else -> "not tried yet"
    }
}

/** Names of the debugging sockets of web views. */
object DevtoolsSocketHelper {
    private const val PREFIX = "webview_devtools_remote_"
    private val SOCKET = Regex("$PREFIX([1-9][0-9]*)")
    private val UID_LINE = Regex("""(?m)^Uid:[ \t]*(\d+)""")

    fun name(pid: Int): String = PREFIX + pid

    fun pidOf(name: String): Int? = SOCKET.matchEntire(name)?.groupValues?.get(1)?.toIntOrNull()

    /** The real uid from the text of `/proc/<pid>/status`. */
    fun procUid(status: String): Int? = UID_LINE.find(status)?.groupValues?.get(1)?.toIntOrNull()
}

object WirelessMissingCheck {
    /** Off is not missing, except on phones whose maker removes the switch and leaves the setting. */
    fun missing(settingValue: String?, vendorRemovesIt: Boolean): Boolean =
        settingValue == null || vendorRemovesIt && settingValue != "1"
}
