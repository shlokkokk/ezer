package com.shlok.ezer.core.engine.safety.gate

/**
 * Classifies shell and root commands as [Kind.ReadOnly] or [Kind.Changes].
 *
 * Uses a strict allow-list: any shell substitution, backtick, open quote, redirect
 * other than /dev/null, foreign binary path, unknown env var, or unknown command
 * counts as [Kind.Changes]. Fixes S17 (dumpsys and date allow-lists).
 */
object RootCommandClass {
    enum class Kind { ReadOnly, Changes }

    const val SYSTEM_COMMAND_PATH: String = "/system/bin"

    private val ALLOWED_BIN_DIRS = setOf("/system/bin", "/system/xbin", "/vendor/bin", "/sbin", "/bin", "/usr/bin")
    private val ALLOWED_ENV_VARS = setOf("LANG", "LC_ALL")
    private val ENV_ASSIGN = Regex("^([A-Za-z_][A-Za-z0-9_]*)=.*")

    private val SIMPLE_READERS = setOf(
        "ls", "cat", "head", "tail", "grep", "egrep", "fgrep", "wc", "stat", "file",
        "readlink", "realpath", "dirname", "basename", "pwd", "whoami", "id", "uname",
        "uptime", "df", "du", "free", "ps", "top", "pgrep", "pidof", "which", "echo",
        "printf", "true", "false", "test", "[", "getprop", "getenforce", "wm", "cut",
        "tr", "uniq", "diff", "cmp", "md5sum", "sha1sum", "sha256sum", "strings", "xxd",
        "od", "hexdump", "seq", "expr", "env", "printenv", "lsof", "netstat", "ss", "ip",
        "ifconfig", "arp", "route", "ping", "nslookup", "getevent",
    )

    private val DUMPSYS_READ_SUBS = setOf(
        "activity", "window", "package", "battery", "batterystats", "meminfo", "cpuinfo",
        "diskstats", "gfxinfo", "display", "power", "alarm", "connectivity", "wifi",
        "bluetooth_manager", "telephony.registry", "location", "notification", "audio",
        "media.audio_flinger", "media.camera", "sensorservice", "input", "accessibility",
        "deviceidle", "netstats", "procstats", "usagestats", "jobscheduler", "account",
        "user", "SurfaceFlinger", "clipboard", "statusbar", "settings", "thermalservice",
    )

    private val DUMPSYS_BAD_FLAGS = Regex(
        "(?:--reset|--clear|--unban|--ban|--enable|--disable|--force|--kill|reset-stats|flush|\\brun\\b|\\bset\\b|\\bwrite\\b|\\bdelete\\b|\\bremove\\b|\\badd\\b|\\bupdate\\b)",
        RegexOption.IGNORE_CASE,
    )

    private val SQL_WRITE = Regex(
        "\\b(?:insert|update|delete|drop|alter|create|replace|attach|detach|vacuum|reindex|pragma|load_extension|begin|commit|rollback)\\b",
        RegexOption.IGNORE_CASE,
    )

    fun classify(command: String): Kind {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return Kind.Changes
        if (hasUnsafeSyntax(trimmed)) return Kind.Changes
        val segments = splitSegments(trimmed) ?: return Kind.Changes
        if (segments.isEmpty()) return Kind.Changes
        for (seg in segments) {
            if (!isReadOnlySegment(seg)) return Kind.Changes
        }
        return Kind.ReadOnly
    }

    /** Rejects command substitution ($), backticks, and unbalanced quotes. */
    private fun hasUnsafeSyntax(s: String): Boolean {
        var inSingle = false
        var inDouble = false
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '\\' && !inSingle -> { i += 2; continue }
                c == '\'' && !inDouble -> inSingle = !inSingle
                c == '"' && !inSingle -> inDouble = !inDouble
                !inSingle && (c == '`' || c == '$') -> return true
            }
            i++
        }
        return inSingle || inDouble
    }

    private fun splitSegments(s: String): List<List<String>>? {
        val segments = mutableListOf<List<String>>()
        val current = mutableListOf<String>()
        val buf = StringBuilder()
        var inSingle = false
        var inDouble = false
        var i = 0

        fun flushToken() {
            if (buf.isNotEmpty()) {
                current.add(buf.toString())
                buf.setLength(0)
            }
        }
        fun flushSegment() {
            flushToken()
            if (current.isNotEmpty()) {
                segments.add(current.toList())
                current.clear()
            }
        }

        while (i < s.length) {
            val c = s[i]
            when {
                c == '\\' && !inSingle && i + 1 < s.length -> {
                    buf.append(s[i + 1])
                    i += 2
                    continue
                }
                c == '\'' && !inDouble -> inSingle = !inSingle
                c == '"' && !inSingle -> inDouble = !inDouble
                !inSingle && !inDouble && (c == ';' || c == '\n' || c == '|' || c == '&') -> {
                    if (i + 1 < s.length && (s[i + 1] == '|' || s[i + 1] == '&')) {
                        // Allow 2>&1 style fd duplication when handled in redirects
                        if (buf.length == 1 && buf[0].isDigit() && c == '&') {
                            buf.append(c)
                            i++
                            continue
                        }
                        flushSegment()
                        i += 2
                        continue
                    }
                    flushSegment()
                    i++
                    continue
                }
                !inSingle && !inDouble && c.isWhitespace() -> flushToken()
                else -> buf.append(c)
            }
            i++
        }
        flushSegment()
        return segments
    }

    private fun isReadOnlySegment(rawTokens: List<String>): Boolean {
        val tokens = stripSafeRedirects(rawTokens) ?: return false
        var i = 0
        while (i < tokens.size) {
            val m = ENV_ASSIGN.matchEntire(tokens[i]) ?: break
            if (m.groupValues[1] !in ALLOWED_ENV_VARS) return false
            i++
        }
        if (i >= tokens.size) return false
        var cmdToken = tokens[i]
        var args = tokens.subList(i + 1, tokens.size)

        // Check path if given
        if ('/' in cmdToken) {
            val dir = cmdToken.substringBeforeLast('/')
            if (dir !in ALLOWED_BIN_DIRS) return false
            cmdToken = cmdToken.substringAfterLast('/')
        }
        var cmd = cmdToken.lowercase()

        // toybox / busybox wrapper: judge the applet itself
        if (cmd == "toybox" || cmd == "busybox") {
            if (args.isEmpty()) return false
            cmd = args[0].lowercase()
            args = args.drop(1)
        }

        return when {
            cmd == "dumpsys" -> isReadOnlyDumpsys(args)
            cmd == "date" -> isReadOnlyDate(args)
            cmd == "sort" -> args.none { it == "-o" || it.startsWith("--output") }
            cmd == "find" -> args.none { it in setOf("-delete", "-exec", "-execdir", "-ok", "-okdir", "-fprint", "-fprintf", "-fls") }
            cmd == "logcat" -> args.none { it in setOf("-c", "--clear", "-f", "-r", "-n") }
            cmd == "pm" -> isReadOnlyPm(args)
            cmd == "cmd" -> isReadOnlyCmd(args)
            cmd == "settings" -> args.firstOrNull()?.lowercase() in setOf("get", "list")
            cmd == "sqlite3" -> isReadOnlySqlite(args)
            cmd == "sed" -> args.none { it == "-i" || it.startsWith("-i") || it == "--in-place" }
            cmd == "wm" -> args.firstOrNull()?.lowercase() in setOf("size", "density") && args.size == 1
            cmd == "ip" -> args.none { it in setOf("add", "del", "delete", "set", "flush", "change", "replace") }
            cmd == "ifconfig" -> args.size <= 1
            cmd == "route" -> args.none { it in setOf("add", "del") }
            cmd == "arp" -> args.none { it in setOf("-s", "-d") }
            cmd in SIMPLE_READERS -> true
            else -> false
        }
    }

    private fun stripSafeRedirects(tokens: List<String>): List<String>? {
        val out = mutableListOf<String>()
        var i = 0
        while (i < tokens.size) {
            val t = tokens[i]
            when {
                t == "2>&1" || t == ">/dev/null" || t == "2>/dev/null" || t == "1>/dev/null" || t == "&>/dev/null" -> {
                    i++
                }
                t == ">" || t == ">>" || t == "1>" || t == "2>" || t == "&>" -> {
                    val target = tokens.getOrNull(i + 1) ?: return null
                    if (target != "/dev/null") return null
                    i += 2
                }
                t.startsWith(">") || t.startsWith("1>") || t.startsWith("2>") || t.startsWith("&>") -> {
                    val target = t.substringAfter('>')
                    if (target != "/dev/null" && target != "&1") return null
                    i++
                }
                else -> {
                    out.add(t)
                    i++
                }
            }
        }
        return out
    }

    private fun isReadOnlyDumpsys(args: List<String>): Boolean {
        if (args.isEmpty()) return true
        val joined = args.joinToString(" ")
        if (DUMPSYS_BAD_FLAGS.containsMatchIn(joined)) return false
        val first = args.firstOrNull { !it.startsWith("-") } ?: return true
        if (first !in DUMPSYS_READ_SUBS && first != "-l") return false
        // Reject mutating extra subcommands on services that accept verbs
        val after = args.dropWhile { it != first }.drop(1)
        if (after.any { it.lowercase() in setOf("reset", "clear", "flush", "run", "ban", "unban", "set", "delete", "enable", "disable", "force-stop") }) {
            return false
        }
        return true
    }

    private fun isReadOnlyDate(args: List<String>): Boolean {
        if (args.isEmpty()) return true
        return args.all { it.startsWith("+") || it in setOf("-u", "--utc", "-R", "-I") || it.startsWith("--date=") || it == "-d" } &&
            args.none { it.all(Char::isDigit) && it.length >= 4 }
    }

    private fun isReadOnlyPm(args: List<String>): Boolean {
        val sub = args.firstOrNull()?.lowercase() ?: return false
        return sub in setOf("list", "path", "dump", "get-max-users", "get-install-location", "resolve-activity", "query-activities", "query-services", "query-receivers")
    }

    private fun isReadOnlyCmd(args: List<String>): Boolean {
        val svc = args.firstOrNull()?.lowercase() ?: return false
        return when (svc) {
            "package" -> isReadOnlyPm(args.drop(1))
            "activity" -> args.getOrNull(1)?.lowercase() in setOf("get-current-user", "list-users")
            "settings" -> args.getOrNull(1)?.lowercase() in setOf("get", "list")
            else -> false
        }
    }

    private fun isReadOnlySqlite(args: List<String>): Boolean {
        val rest = args.filter { !it.startsWith("-") }
        if (rest.size < 2) return false
        val sql = rest.drop(1).joinToString(" ").trim()
        if (sql.isEmpty()) return false
        if (SQL_WRITE.containsMatchIn(sql)) return false
        if (sql.startsWith(".tables", ignoreCase = true) || sql.startsWith(".schema", ignoreCase = true)) {
            // Reject multi-statement dot-commands (newlines or semicolons).
            return '\n' !in sql && '\r' !in sql && ';' !in sql
        }
        return sql.startsWith("select", ignoreCase = true)
    }
}
