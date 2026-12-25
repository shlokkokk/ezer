package com.shlok.ezer.core.safety.gate

object RootCommandClass {
    enum class Kind { ReadOnly, Changes }

    
    const val SYSTEM_COMMAND_PATH = "/system/bin"

    fun classify(command: String): Kind {
        val commands = split(command) ?: return Kind.Changes
        if (commands.isEmpty()) return Kind.Changes
        return if (commands.all(::readOnly)) Kind.ReadOnly else Kind.Changes
    }

    
    private val READERS = setOf(
        "ls", "cat", "head", "tail", "wc", "stat", "du", "df", "grep", "egrep", "fgrep", "id", "whoami", "uname", "getprop",
        "ps", "pwd", "echo", "printf", "file", "md5sum", "sha1sum", "sha256sum", "sha512sum", "readlink", "realpath",
        "basename", "dirname", "test", "[", "true", "false", "which", "uptime", "free", "cut", "tr", "strings",
        "od", "hexdump", "cmp", "diff", "base64", "getenforce", "lsof", "netstat", "nproc", "printenv", "cd",
        "sleep", "lsattr", "nl", "column", "comm", "expr", "seq", "rev", "fold", "tac",
    )

    
    private val DUMPSYS_WRITES = setOf("set", "reset", "unplug", "force-idle", "unforce", "enable", "disable", "step", "whitelist", "tempwhitelist", "put", "delete", "clear",
        "flush", "ban", "unban", "write", "commit", "start", "stop", "kill", "load", "lock", "unlock", "force", "run", "remove", "add", "grant", "revoke", "simulate")

    /** Words after the service name that only choose what is shown. Any other word could be an order to the service. */
    private val DUMPSYS_WORDS = setOf(
        "activities", "activity", "services", "service", "broadcasts", "broadcast", "providers", "provider", "processes", "recents", "recent", "top", "intents", "intent",
        "permissions", "permission", "package", "packages", "windows", "window", "displays", "display", "tokens", "sessions", "policy", "visible", "all", "history", "users",
        "uids", "containers", "starter", "lastanr", "oom", "settings", "shared-users", "features", "libraries", "verifiers", "preferred", "dexopt", "surfaces", "input", "summary",
    )

    
    private val PM_READ = setOf(
        "list", "path", "dump", "resolve-activity", "query-activities", "query-services", "query-receivers",
        "get-install-location", "get-max-users", "get-max-running-users", "has-feature", "get-app-links", "get-privapp-permissions",
    )

    
    private val APP_FUNCTION_READ = setOf("list-app-functions", "is-enabled", "help")

    private val PRAGMA_READ = setOf(
        "table_info", "table_xinfo", "table_list", "index_list", "index_info", "index_xinfo", "foreign_key_list", "database_list",
        "user_version", "schema_version", "application_id", "page_count", "page_size", "integrity_check", "quick_check",
        "compile_options", "encoding", "journal_mode", "function_list", "collation_list", "freelist_count",
    )

    
    private val SQLITE_DOT_READ = setOf(".tables", ".schema", ".indexes", ".indices", ".headers", ".mode", ".dump", ".databases", ".fullschema", ".show", ".width", ".nullvalue", ".separator")

    private val SQLITE_FLAGS = setOf(
        "-header", "-noheader", "-csv", "-json", "-line", "-list", "-column", "-html", "-box", "-table", "-markdown", "-readonly",
        "-batch", "-bail", "-echo", "-quote", "-tabs", "-ascii",
    )
    private val SQLITE_OPTS_WITH_VALUE = setOf("-separator", "-newline", "-nullvalue")

    private fun readOnly(words: List<String>): Boolean {
        val assignments = words.takeWhile(ASSIGNMENT::matches)
        if (assignments.any { it.substringBefore('=') !in LOCALE_ASSIGNMENTS }) return false
        val rest = words.drop(assignments.size)
        if (rest.isEmpty()) return true
        var name = rest[0]
        var args = rest.drop(1)
        if ('$' in name) return false
        name = name.removePrefix("$SYSTEM_COMMAND_PATH/")
        if ('/' in name) return false
        if ((name == "toybox" || name == "busybox") && args.isNotEmpty()) {
            name = args[0]
            args = args.drop(1)
        }
        return when (name) {
            in READERS -> true
            "dumpsys" -> dumpsysReadOnly(args)
            "date" -> dateReadOnly(args)
            "sort" -> args.none { (it.startsWith("-") && !it.startsWith("--") && 'o' in it) || it.startsWith("--output") }
            "uniq" -> args.count { !it.startsWith("-") } <= 1
            "find" -> args.none { it in FIND_WRITES }
            "logcat" -> logcatReadOnly(args)
            "dmesg" -> args.none { it in DMESG_WRITES }
            "mount" -> args.isEmpty()
            "env" -> args.isEmpty()
            "pm" -> args.firstOrNull() in PM_READ
            "cmd" -> args.firstOrNull() == "package" && args.getOrNull(1) in PM_READ ||
                args.firstOrNull() == "app_function" && args.getOrNull(1) in APP_FUNCTION_READ
            "settings" -> args.dropWhile { it.startsWith("--") || it.all(Char::isDigit) }.firstOrNull().let { it == "get" || it == "list" }
            "sqlite3" -> sqliteReadOnly(args)
            else -> false
        }
    }

    private fun dumpsysReadOnly(args: List<String>): Boolean {
        val own = args.dropWhile { it.startsWith("-") || it.all(Char::isDigit) }
        // A name with a dot is an app, one with a slash a screen of it.
        return args.none { a -> a.trimStart('-').split('-', '=').any { it in DUMPSYS_WRITES } || a in DUMPSYS_WRITES } &&
            own.drop(1).all { a -> a.startsWith("-") || a.all(Char::isDigit) || '.' in a || a.lowercase() in DUMPSYS_WORDS }
    }

    /** A bare number sets the clock. */
    private fun dateReadOnly(args: List<String>): Boolean {
        var i = 0
        while (i < args.size) {
            val a = args[i++]
            when {
                a.startsWith("+") || a == "-u" || a == "-R" || a.startsWith("-I") -> Unit
                a == "-d" || a == "-r" || a == "-D" -> i++
                else -> return false
            }
        }
        return true
    }

    private val ASSIGNMENT = Regex("[A-Za-z_][A-Za-z0-9_]*=.*")
    private val LOCALE_ASSIGNMENTS = setOf("LANG", "LC_ALL")
    private val FIND_WRITES = setOf("-delete", "-exec", "-execdir", "-ok", "-okdir", "-fprint", "-fprint0", "-fprintf", "-fls")
    private val LOGCAT_READ_FLAGS = setOf("-d", "-D", "-h", "-L", "-g", "-S", "-p", "-s", "-B", "--help", "--last", "--statistics")
    private val LOGCAT_READ_LONG_VALUES = setOf("--buffer", "--format", "--max-count", "--pid", "--regex", "--tail", "--uid")
    private val LOGCAT_READ_VALUES = LOGCAT_READ_LONG_VALUES + setOf("-b", "-e", "-m", "-t", "-T", "-v")
    private val LOGCAT_FILTER = Regex("[A-Za-z0-9_.][A-Za-z0-9_.:-]*")
    private val DMESG_WRITES = setOf("-c", "-C", "-n", "--clear", "--console-level", "--read-clear")

    
    private fun logcatReadOnly(args: List<String>): Boolean {
        var i = 0
        while (i < args.size) {
            val arg = args[i++]
            when {
                arg == "--" -> return true
                arg in LOGCAT_READ_FLAGS || LOGCAT_FILTER.matches(arg) -> Unit
                arg in LOGCAT_READ_VALUES -> {
                    val value = args.getOrNull(i++) ?: return false
                    if (value.isEmpty() || value.any { it in "*?[{" }) return false
                }
                '=' in arg && arg.substringBefore('=') in LOGCAT_READ_LONG_VALUES -> {
                    if (arg.substringAfter('=').any { it in "*?[{" }) return false
                }
                else -> return false
            }
        }
        return true
    }

    
    private fun sqliteReadOnly(args: List<String>): Boolean {
        val sql = mutableListOf<String>()
        var db: String? = null
        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                db == null && a in SQLITE_FLAGS -> Unit
                db == null && a in SQLITE_OPTS_WITH_VALUE -> i++
                db == null && a == "-cmd" -> { sql += args.getOrNull(i + 1) ?: return false; i++ }
                db == null && a.startsWith("-") -> return false
                db == null -> db = a
                else -> sql += a
            }
            i++
        }
        if (db == null || sql.isEmpty()) return false
        val statements = sql.flatMap { it.split(';') }.map { it.trim() }.filter { it.isNotEmpty() }
        return statements.isNotEmpty() && statements.all(::sqlReadOnly)
    }

    private fun sqlReadOnly(s: String): Boolean {
        val lower = s.lowercase()
        if (lower.startsWith(".")) return lower.split(Regex("\\s+")).first() in SQLITE_DOT_READ
        val first = lower.split(Regex("[\\s(]+")).first()
        return when (first) {
            "select", "explain" -> WRITE_SQL.none { Regex("\\b$it\\b").containsMatchIn(lower) }
            "pragma" -> '=' !in lower && lower.removePrefix("pragma").trim().substringBefore('(').trim().substringAfter('.') in PRAGMA_READ
            else -> false
        }
    }

    
    private val WRITE_SQL = listOf("insert", "update", "delete", "replace", "drop", "create", "alter", "attach", "detach", "vacuum", "reindex", "load_extension", "writefile", "edit")

    
    private fun split(command: String): List<List<String>>? {
        val commands = mutableListOf<List<String>>()
        var words = mutableListOf<String>()
        val word = StringBuilder()
        var inWord = false
        var single = false
        var double = false
        var i = 0
        fun endWord() {
            if (inWord) words += word.toString()
            word.clear()
            inWord = false
        }
        fun endCommand() {
            endWord()
            if (words.isNotEmpty()) commands += words
            words = mutableListOf()
        }
        while (i < command.length) {
            val c = command[i]
            val next = command.getOrNull(i + 1)
            when {
                single -> if (c == '\'') single = false else word.append(c)
                c == '\\' && next != null -> { word.append(next); inWord = true; i++ }
                c == '`' -> return null
                c == '$' -> return null
                double -> when (c) {
                    '"' -> double = false
                    else -> word.append(c)
                }
                c == '\'' -> { single = true; inWord = true }
                c == '"' -> { double = true; inWord = true }
                c == '>' || (c == '&' && next == '>') -> {
                    if (inWord && word.all(Char::isDigit)) { word.clear(); inWord = false } else endWord()
                    i += if (c == '&') 2 else 1
                    if (command.getOrNull(i) == '>' || command.getOrNull(i) == '|') i++
                    if (command.getOrNull(i) == '&') {
                        i++
                        val fd = command.drop(i).takeWhile { it.isDigit() || it == '-' }
                        if (fd.isEmpty()) return null
                        i += fd.length
                        continue
                    }
                    while (command.getOrNull(i)?.isWhitespace() == true) i++
                    val target = command.drop(i).takeWhile { !it.isWhitespace() && it !in ";&|()<>" }
                    if (target != "/dev/null") return null
                    i += target.length
                    continue
                }
                c == '<' -> {
                    if (inWord && word.all(Char::isDigit)) { word.clear(); inWord = false } else endWord()
                    if (next == '<' || next == '>' || next == '(') return null
                    i++
                    while (command.getOrNull(i)?.isWhitespace() == true) i++
                    val target = command.drop(i).takeWhile { !it.isWhitespace() && it !in ";&|()<>" }
                    if (target.isEmpty() || '$' in target) return null
                    i += target.length
                    continue
                }
                c in ";&|\n()" -> endCommand()
                c.isWhitespace() -> endWord()
                else -> { word.append(c); inWord = true }
            }
            i++
        }
        if (single || double) return null
        endCommand()
        return commands.map { w -> w.filter { it != "{" && it != "}" } }.filter { it.isNotEmpty() }
    }
}
