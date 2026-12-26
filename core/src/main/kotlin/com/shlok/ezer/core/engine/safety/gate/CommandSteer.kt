package com.shlok.ezer.core.engine.safety.gate

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot

/**
 * Classifies shell commands that bypass phone tools or screen safety gates (S2).
 *
 * Rules kept exact:
 * - Calls from the shell are NEVER run, in any mode.
 * - Touch and key commands (including with full paths like /system/bin/input) are refused from the first one on.
 * - Uninstalling and clearing app data (pm uninstall, pm clear) are flagged by [resetsApp]
 *   so Balanced asks and Autonomous does not.
 */
object CommandSteer {
    enum class Purpose(val feedbackKey: String) {
        Gesture("system_command.use_gesture"),
        Type("system_command.use_type"),
        Key("system_command.use_key"),
        Launch("system_command.use_launch"),
        Share("system_command.use_share"),
        AppAction("system_command.use_app_action"),
        Call("system_command.use_call"),
    }

    private val SHELL_SPLIT = Regex("[;&|\\n]+")
    private val SPACE_SPLIT = Regex("\\s+")
    private val WRAPPER_BINS = setOf("sh", "bash", "ash", "toybox", "busybox", "su", "env", "nohup", "exec", "command")
    private val ENV_ASSIGN = Regex("^[A-Za-z_][A-Za-z0-9_]*=.*")
    private val TEL_URI = Regex("tel:", RegexOption.IGNORE_CASE)
    private val CALL_INTENT = Regex("android\\.intent\\.action\\.CALL", RegexOption.IGNORE_CASE)
    private val SEND_INTENT = Regex("android\\.intent\\.action\\.SEND", RegexOption.IGNORE_CASE)
    private val RESET_VERBS = setOf("uninstall", "clear")
    private val DIAL_ACTION = "android.intent.action.DIAL"

    fun refuses(purpose: Purpose?, alreadySteered: Boolean): Boolean {
        if (purpose == null) return false
        return always(purpose) || alreadySteered
    }

    fun always(purpose: Purpose?): Boolean = when (purpose) {
        Purpose.Gesture, Purpose.Type, Purpose.Key, Purpose.Call -> true
        Purpose.Launch, Purpose.Share, Purpose.AppAction, null -> false
    }

    fun touchesUnseen(command: String, screen: ScreenSnapshot?): Boolean =
        touchesScreen(command) && (screen == null || screen.elements.isEmpty())

    fun touchesScreen(command: String): Boolean {
        val p = purpose(command)
        return p == Purpose.Gesture || p == Purpose.Type || p == Purpose.Key
    }

    /**
     * Flags `pm uninstall`, `pm clear`, and `cmd package uninstall|clear`,
     * including quoted binaries, wrapper prefixes (`su 0 sh -c ...`), and flags between
     * `pm` and the subcommand (e.g. `pm --user 0 uninstall ...`).
     */
    fun resetsApp(command: String): Boolean {
        if (command.isBlank()) return false
        for (seg in SHELL_SPLIT.split(command)) {
            val tokens = stripPrefixes(tokenize(seg.trim()))
            if (tokens.isEmpty()) continue
            val bin = baseName(tokens[0]).lowercase()
            val args = tokens.drop(1)
            val subArgs = when {
                bin == "pm" -> args
                bin == "cmd" && args.firstOrNull()?.lowercase() == "package" -> args.drop(1)
                else -> continue
            }
            val sub = firstNonFlag(subArgs)?.lowercase()
            if (sub in RESET_VERBS) return true
        }
        return false
    }

    fun purpose(command: String): Purpose? {
        if (command.isBlank()) return null
        val segments = SHELL_SPLIT.split(command)
        var found: Purpose? = null
        for (seg in segments) {
            val p = segmentPurpose(seg.trim()) ?: continue
            // Always prefer an always-refused purpose (Call, Gesture, Type, Key) over softer ones.
            if (always(p)) return p
            if (found == null) found = p
        }
        return found
    }

    private fun segmentPurpose(seg: String): Purpose? {
        if (seg.isEmpty()) return null
        val tokens = stripPrefixes(tokenize(seg))
        if (tokens.isEmpty()) return null
        val bin = baseName(tokens[0]).lowercase()
        val args = tokens.drop(1)
        val joined = args.joinToString(" ")

        return when (bin) {
            "input" -> {
                val sub = args.firstOrNull { !it.startsWith("-") }?.lowercase() ?: return null
                when (sub) {
                    "tap", "swipe", "draganddrop", "roll", "motionevent" -> Purpose.Gesture
                    "text" -> Purpose.Type
                    "keyevent", "keycombination" -> Purpose.Key
                    else -> null
                }
            }
            "sendevent" -> Purpose.Gesture
            "monkey" -> if (args.any { it == "-p" || it == "-f" }) Purpose.Launch else Purpose.Gesture
            "am" -> {
                val sub = args.firstOrNull()?.lowercase() ?: return null
                when (sub) {
                    "start", "start-activity", "startservice", "broadcast" -> when {
                        isCallIntent(args) -> Purpose.Call
                        SEND_INTENT.containsMatchIn(joined) -> Purpose.Share
                        sub == "start" || sub == "start-activity" -> Purpose.Launch
                        else -> Purpose.AppAction
                    }
                    else -> null
                }
            }
            "cmd" -> {
                val service = args.firstOrNull()?.lowercase() ?: return null
                val restArgs = args.drop(1)
                val rest = restArgs.joinToString(" ")
                when (service) {
                    "activity" -> when {
                        isCallIntent(restArgs) -> Purpose.Call
                        SEND_INTENT.containsMatchIn(rest) -> Purpose.Share
                        rest.startsWith("start", ignoreCase = true) -> Purpose.Launch
                        else -> null
                    }
                    "telecom" -> if (rest.contains("call", ignoreCase = true)) Purpose.Call else null
                    "phone" -> if (rest.contains("call", ignoreCase = true)) Purpose.Call else null
                    else -> null
                }
            }
            "service" -> {
                if (joined.contains("call", ignoreCase = true) &&
                    (joined.contains("phone", ignoreCase = true) || joined.contains("telecom", ignoreCase = true))
                ) Purpose.Call else null
            }
            else -> null
        }
    }

    /** Checks the `-a` action flag specifically so a stray "dial" string elsewhere cannot mask a `tel:` call. */
    private fun isCallIntent(args: List<String>): Boolean {
        val actionValues = mutableListOf<String>()
        var hasTelUri = false
        var i = 0
        while (i < args.size) {
            val a = args[i]
            if ((a == "-a" || a == "--action") && i + 1 < args.size) {
                actionValues.add(args[i + 1])
                i += 2
                continue
            }
            if (a.startsWith("-a=")) actionValues.add(a.substringAfter('='))
            if (TEL_URI.containsMatchIn(a)) hasTelUri = true
            i++
        }
        if (actionValues.any { CALL_INTENT.containsMatchIn(it) }) return true
        if (hasTelUri) {
            val isExplicitDial = actionValues.isNotEmpty() && actionValues.all { it.equals(DIAL_ACTION, ignoreCase = true) }
            return !isExplicitDial
        }
        return false
    }

    private fun firstNonFlag(args: List<String>): String? {
        var i = 0
        while (i < args.size) {
            val a = args[i]
            if (a == "--user" || a == "-u") {
                i += 2
                continue
            }
            if (a.startsWith("-")) {
                i++
                continue
            }
            return a
        }
        return null
    }

    private fun tokenize(segment: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var quote: Char? = null
        var escaped = false
        for (ch in segment) {
            when {
                escaped -> { cur.append(ch); escaped = false }
                ch == '\\' && quote != '\'' -> escaped = true
                quote != null -> if (ch == quote) quote = null else cur.append(ch)
                ch == '\'' || ch == '"' -> quote = ch
                ch.isWhitespace() -> if (cur.isNotEmpty()) { out.add(cur.toString()); cur.setLength(0) }
                else -> cur.append(ch)
            }
        }
        if (cur.isNotEmpty()) out.add(cur.toString())
        return out
    }

    private fun stripPrefixes(tokens: List<String>, depth: Int = 0): List<String> {
        if (depth > 8) return tokens
        var i = 0
        while (i < tokens.size) {
            val t = tokens[i]
            val base = baseName(t).lowercase()
            when {
                ENV_ASSIGN.matches(t) -> i++
                base == "-c" && i > 0 -> i++
                base == "su" -> {
                    i++
                    while (i < tokens.size) {
                        val opt = tokens[i]
                        when {
                            opt == "-c" && i + 1 < tokens.size -> {
                                return stripPrefixes(tokenize(tokens[i + 1]), depth + 1)
                            }
                            opt.startsWith("-") -> i++
                            opt.all(Char::isDigit) || opt == "root" || opt == "shell" -> i++
                            else -> break
                        }
                    }
                }
                base in WRAPPER_BINS -> {
                    i++
                    while (i < tokens.size && tokens[i].startsWith("-")) {
                        val opt = tokens[i]
                        i++
                        if (opt == "-c" && i < tokens.size) {
                            return stripPrefixes(tokenize(tokens[i]), depth + 1)
                        }
                    }
                }
                else -> break
            }
        }
        return if (i < tokens.size) tokens.subList(i, tokens.size) else emptyList()
    }

    private fun baseName(path: String): String {
        val slash = path.lastIndexOf('/')
        return if (slash >= 0) path.substring(slash + 1) else path
    }
}
