package com.shlok.ezer.core.engine.safety.gate

/** Tells commands that only show something from all others. What is not known to be harmless counts as a change. */
object RootCommandClass {
    enum class Kind { ReadOnly, Changes }

    const val SYSTEM_COMMAND_PATH = "/system/bin"

    fun classify(command: String): Kind {
        val commands = ShellWords.commands(command)
        return if (!commands.isNullOrEmpty() && commands.all(::reads)) Kind.ReadOnly else Kind.Changes
    }

    /** What each command may be given while it only reads. */
    private val READERS: Map<String, (List<String>) -> Boolean> = buildMap {
        val anything = "ls cat head tail wc stat du df grep egrep fgrep id whoami uname getprop ps pwd echo printf file md5sum sha1sum sha256sum sha512sum readlink realpath basename dirname " +
            "test [ true false which uptime free cut tr strings od hexdump cmp diff base64 getenforce lsof netstat nproc printenv cd sleep lsattr nl column comm expr seq rev fold tac"
        anything.split(' ').forEach { put(it) { true } }
        for (name in listOf("mount", "env")) put(name) { it.isEmpty() }
        put("date", ::showsDate)
        put("dumpsys", ::showsService)
        put("logcat", ::showsLog)
        put("sqlite3", ::queries)
        put("dmesg") { args -> args.none { it.startsWith("--clear") || it.startsWith("--console") || it.startsWith("--read-clear") || !it.startsWith("--") && it.startsWith("-") && it.any { c -> c in "cCn" } } }
        put("sort") { args -> args.none { it.startsWith("--o") || it.startsWith("-") && !it.startsWith("--") && 'o' in it } }
        put("uniq") { args -> args.count { !it.startsWith("-") } <= 1 }
        put("find") { args -> args.none { it == "-delete" || FIND_ACTS.any(it::startsWith) } }
        put("pm") { it.firstOrNull() in PM_SHOWS }
        put("cmd") { args -> args.getOrNull(1) in when (args.firstOrNull()) { "package" -> PM_SHOWS; "app_function" -> APP_FUNCTION_SHOWS; else -> emptySet() } }
        put("settings") { args -> args.firstOrNull { !it.startsWith("--") && !it.all(Char::isDigit) }.let { it == "get" || it == "list" } }
    }

    private fun reads(words: List<String>): Boolean {
        val command = words.dropWhile { it.startsWith("LANG=") || it.startsWith("LC_ALL=") }
        val name = command.firstOrNull()?.removePrefix("$SYSTEM_COMMAND_PATH/") ?: return true
        val called = if (name in BOXES && command.size > 1) command.drop(1) else listOf(name) + command.drop(1)
        return READERS[called.first()]?.invoke(called.drop(1)) == true
    }

    private val BOXES = setOf("toybox", "busybox")
    private val FIND_ACTS = listOf("-exec", "-ok", "-fprint", "-fls")
    private val PM_SHOWS = words(
        "list path dump resolve-activity query-activities query-services query-receivers get-install-location get-max-users get-max-running-users has-feature get-app-links get-privapp-permissions",
    )
    private val APP_FUNCTION_SHOWS = words("list-app-functions is-enabled help")

    /** A bare number sets the clock. */
    private fun showsDate(args: List<String>): Boolean = options(args, takesNext = { it == "-d" || it == "-r" || it == "-D" }) { it.startsWith("+") || it == "-u" || it == "-R" || it.startsWith("-I") }

    // dumpsys

    private val ORDERS = words(
        "set reset unplug force-idle unforce enable disable step whitelist tempwhitelist put delete clear flush ban unban write commit start stop kill load lock unlock force run remove add grant revoke simulate",
    )

    /** Words behind the service that only choose what is shown. Any other could be an order to it. */
    private val VIEWS = words(
        "activities activity services service broadcasts broadcast providers provider processes recents recent top intents intent permissions permission package packages windows window displays display " +
            "tokens sessions policy visible all history users uids containers starter lastanr oom settings shared-users features libraries verifiers preferred dexopt surfaces input summary",
    )

    private fun showsService(args: List<String>): Boolean {
        fun number(a: String) = a.all(Char::isDigit)
        if (args.any { a -> a in ORDERS || a.trimStart('-').split('-', '=').any(ORDERS::contains) }) return false
        // A name with a dot is an app or one of its screens.
        return args.dropWhile { it.startsWith("-") || number(it) }.drop(1).all { it.startsWith("-") || number(it) || '.' in it || it.lowercase() in VIEWS }
    }

    // logcat

    private val LOG_FLAGS = words("-d -D -h -L -g -S -p -s -B --help --last --statistics")
    private val LOG_VALUES = words("--buffer --format --max-count --pid --regex --tail --uid")
    private val LOG_SHORT_VALUES = words("-b -e -m -t -T -v")
    private val LOG_FILTER = Regex("[A-Za-z0-9_.][A-Za-z0-9_.:-]*")

    private fun showsLog(args: List<String>): Boolean {
        fun plain(value: String) = value.none { it in "*?[{" }
        return options(args.takeWhile { it != "--" }, takesNext = { it in LOG_VALUES || it in LOG_SHORT_VALUES }, value = { it.isNotEmpty() && plain(it) }) {
            it in LOG_FLAGS || LOG_FILTER.matches(it) || '=' in it && it.substringBefore('=') in LOG_VALUES && plain(it)
        }
    }

    // sqlite3

    private val DB_FLAGS = words("-header -noheader -csv -json -line -list -column -html -box -table -markdown -readonly -batch -bail -echo -quote -tabs -ascii")
    private val DB_VALUES = words("-separator -newline -nullvalue")
    private val DB_SHOWS = words(".tables .schema .indexes .indices .headers .mode .dump .databases .fullschema .show .width .nullvalue .separator")
    private val PRAGMAS = words(
        "table_info table_xinfo table_list index_list index_info index_xinfo foreign_key_list database_list user_version schema_version application_id page_count page_size integrity_check quick_check " +
            "compile_options encoding journal_mode function_list collation_list freelist_count",
    )
    private val SQL_CHANGES = Regex("\\b(?:insert|update|delete|replace|drop|create|alter|attach|detach|vacuum|reindex|load_extension|writefile|edit)\\b")
    private val PRAGMA = Regex("pragma\\s+(?:\\w+\\s*\\.\\s*)?(\\w+)\\s*(?:\\(.*)?", RegexOption.DOT_MATCHES_ALL)

    private fun queries(args: List<String>): Boolean {
        val orders = ArrayList<String>()
        var i = 0
        while (true) {
            val a = args.getOrNull(i++) ?: return false
            when {
                !a.startsWith("-") -> break
                a == "-cmd" -> orders += args.getOrNull(i++) ?: return false
                a in DB_VALUES -> i++
                a !in DB_FLAGS -> return false
            }
        }
        orders += args.drop(i)
        val statements = orders.flatMap { it.split(';') }.map { it.trim().lowercase() }.filter(String::isNotEmpty)
        return statements.isNotEmpty() && statements.all { s ->
            when (s.takeWhile { !it.isWhitespace() && it != '(' }) {
                "select", "explain" -> !SQL_CHANGES.containsMatchIn(s)
                "pragma" -> '=' !in s && PRAGMA.matchEntire(s)?.groupValues?.get(1) in PRAGMAS
                in DB_SHOWS -> '\n' !in s
                else -> false
            }
        }
    }

    /** Whether each argument is [known], or one that takes the next as its [value]. */
    private fun options(args: List<String>, takesNext: (String) -> Boolean, value: (String) -> Boolean = { true }, known: (String) -> Boolean): Boolean {
        var i = 0
        while (i < args.size) {
            val a = args[i++]
            if (known(a)) continue
            if (!takesNext(a)) return false
            val next = args.getOrNull(i++)
            if (next == null || !value(next)) return false
        }
        return true
    }

    private fun words(list: String): Set<String> = list.split(' ').toSet()
}
