package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.KeyInjection
import com.shlok.ezer.core.device.shell.PairingAttempt
import com.shlok.ezer.core.device.shell.PairingScreenReading
import com.shlok.ezer.core.device.shell.RootGrant
import com.shlok.ezer.core.device.shell.RootStart
import com.shlok.ezer.core.device.shell.SuAnswer

/** Pairing code normalization and port validation. */
object PairingCodeParser {
    const val LENGTH = 6
    private val DASHES = setOf('-', '\uFF0D', '\u2010', '\u2011', '\u2013', '\u2014')

    fun normalize(input: String): String? {
        val sb = StringBuilder(LENGTH)
        for (ch in input) {
            if (ch.isWhitespace() || ch in DASHES) continue
            if (Character.isDigit(ch)) {
                val d = Character.getNumericValue(ch)
                if (d !in 0..9) return null
                sb.append(('0'.code + d).toChar())
            } else {
                return null
            }
        }
        return if (sb.length == LENGTH) sb.toString() else null
    }

    fun port(input: String): Int? {
        val n = input.trim().toIntOrNull() ?: return null
        return if (n in 1..65_535) n else null
    }
}

/** Extracts 6-digit pairing codes and host:port endpoints from accessibility screen text. */
object PairingScreenParser {
    private val IPV4_PORT = Regex("""(?:^|\s)(?:\d{1,3}\.){3}\d{1,3}:(\d{1,5})(?:$|\s)""")
    private val IPV6_PORT = Regex("""\[[0-9a-fA-F:%]+\]:(\d{1,5})""")

    fun read(texts: List<String>): PairingScreenReading {
        val codes = LinkedHashSet<String>()
        val ports = LinkedHashSet<Int>()

        for (raw in texts) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            val compact = trimmed.filterNot { it.isWhitespace() }
            if (compact.length == PairingCodeParser.LENGTH && compact.all { Character.isDigit(it) }) {
                val normalized = PairingCodeParser.normalize(compact)
                if (normalized != null) codes += normalized
            }
            for (m in IPV4_PORT.findAll(trimmed)) {
                PairingCodeParser.port(m.groupValues[1])?.let { ports += it }
            }
            for (m in IPV6_PORT.findAll(trimmed)) {
                PairingCodeParser.port(m.groupValues[1])?.let { ports += it }
            }
        }

        val code = if (codes.size == 1) codes.first() else null
        val port = if (ports.size == 1) ports.first() else null
        return PairingScreenReading(code, port)
    }

    fun attempt(
        reading: PairingScreenReading,
        portFound: Boolean,
        status: BuiltinShellStatus,
        tried: Set<String>,
    ): PairingAttempt? {
        val code = reading.code ?: return null
        if (code in tried) return null
        if (reading.port == null && !portFound) return null
        val eligible = when (status) {
            BuiltinShellStatus.NotPaired,
            BuiltinShellStatus.WirelessDebuggingOff,
            -> true
            is BuiltinShellStatus.Failed ->
                status.reason.duringPairing || status.fix == com.shlok.ezer.core.device.shell.BuiltinShellFix.RePair
            else -> false
        }
        return if (eligible) PairingAttempt(code, reading.port) else null
    }
}

/** Locates `su`, parses uid answers, and builds root/shell commands. */
object SuProbeHelper {
    val DIRS = listOf("/system/bin", "/system/xbin", "/sbin", "/vendor/bin", "/su/bin", "/data/adb/magisk", "/data/adb/ksu/bin", "/data/adb/ap/bin")

    fun find(path: String?, exists: (String) -> Boolean): String? {
        val fromPath = path?.split(':')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        for (dir in (fromPath + DIRS).distinct()) {
            val candidate = "$dir/su"
            if (exists(candidate)) return candidate
        }
        return null
    }

    fun uid(output: String): Int? =
        Regex("""uid=(\d+)""").find(output)?.groupValues?.get(1)?.toIntOrNull()
            ?: output.trim().lines().lastOrNull()?.trim()?.toIntOrNull()

    fun answer(output: String, timedOut: Boolean, expectUid: Int): SuAnswer {
        if (timedOut) return SuAnswer.NoAnswer
        val u = uid(output) ?: return SuAnswer.Denied
        return if (u == expectUid) SuAnswer.Granted else SuAnswer.WrongUid
    }

    fun rootArgs(su: String, command: String): List<String> = listOf(su, "-c", command)

    fun shellArgs(su: String, command: String): List<String> = listOf(su, "2000", "-c", command)

    fun rootStartOf(enabled: Boolean, suPresent: Boolean, last: SuAnswer?): RootStart = when {
        !enabled -> RootStart.Off
        !suPresent -> RootStart.Gone
        last == null -> RootStart.Ready
        last == SuAnswer.Granted -> RootStart.Ready
        last == SuAnswer.Denied -> RootStart.Denied
        last == SuAnswer.NoAnswer -> RootStart.NoAnswer
        else -> RootStart.NoShellUid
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

object KeyInjectionDiag {
    fun diagnostics(state: Int?): String = when (state) {
        KeyInjection.OK -> "ok"
        KeyInjection.DENIED -> "DENIED by Android (helper lacks INJECT_EVENTS; a Developer options security switch is off)"
        KeyInjection.NOT_GRANTED -> "not tried yet; helper lacks INJECT_EVENTS (key presses will likely be refused)"
        else -> "not tried yet"
    }
}

object DevtoolsSocketHelper {
    private const val PREFIX = "webview_devtools_remote_"

    fun name(pid: Int): String = "$PREFIX$pid"

    fun pidOf(name: String): Int? {
        if (!name.startsWith(PREFIX)) return null
        val rest = name.removePrefix(PREFIX)
        if (rest.isEmpty() || (rest.length > 1 && rest[0] == '0')) return null
        val pid = rest.toIntOrNull() ?: return null
        return if (pid > 0) pid else null
    }

    fun procUid(status: String): Int? =
        Regex("""(?m)^Uid:\s*(\d+)""").find(status)?.groupValues?.get(1)?.toIntOrNull()
}

object WirelessMissingCheck {
    fun missing(settingValue: String?, vendorRemovesIt: Boolean): Boolean {
        if (settingValue == null) return true
        return vendorRemovesIt && settingValue.trim() != "1"
    }
}
