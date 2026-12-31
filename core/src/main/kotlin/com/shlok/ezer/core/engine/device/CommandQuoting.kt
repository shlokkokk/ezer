package com.shlok.ezer.core.engine.device

/** Shell commands with safe values, and answers that say whether the command worked. */
object CommandQuoting {
    const val WRITE_SECURE_SETTINGS = "android.permission.WRITE_SECURE_SETTINGS"
    const val EXIT_MARK = "__ezer_exit="
    private const val SERVICE_LIST = "enabled_accessibility_services"
    const val READ_ACCESSIBILITY = "settings get secure $SERVICE_LIST"
    const val ENABLE_ACCESSIBILITY = "settings put secure accessibility_enabled 1"
    private const val ACCESSIBILITY_CLASS = "com.shlok.ezer.a11y.EzerAccessibilityService"
    private val PLAIN_WORD = Regex("[A-Za-z0-9._]+")

    /** Short where Android writes it short. With a suffix on the app id only the full class name is right. */
    fun accessibilityService(pkg: String): String = "$pkg/${ACCESSIBILITY_CLASS.removePrefix(pkg)}"

    fun quote(s: String): String = s.split('\'').joinToString("'\\''", "'", "'")

    fun grantWriteSecureSettings(pkg: String): String = "pm grant ${word(pkg)} $WRITE_SECURE_SETTINGS"
    fun revokeWriteSecureSettings(pkg: String): String = "pm revoke ${word(pkg)} $WRITE_SECURE_SETTINGS"
    fun whitelistAdd(pkg: String): String = "cmd deviceidle whitelist +${word(pkg)}"
    fun whitelistRemove(pkg: String): String = "cmd deviceidle whitelist -${word(pkg)}"

    /** Writes [list] as it is. No service left means the setting goes away and accessibility is off. */
    fun writeAccessibility(list: String): List<String> =
        if (list.isEmpty()) listOf("settings delete secure $SERVICE_LIST", "settings put secure accessibility_enabled 0")
        else listOf("settings put secure $SERVICE_LIST ${quote(list)}", ENABLE_ACCESSIBILITY)

    fun checked(command: String): String = "$command 2>&1; echo $EXIT_MARK\$?"

    /** Null means unknown, which is never success. Only the last mark counts: command output may contain one too. */
    fun exitCode(output: String): Int? = parse(output).code

    /** What the command printed, without the mark. */
    fun body(output: String): String = parse(output).body

    fun reason(output: String): String {
        val answer = parse(output)
        val told = answer.body.lines().map { it.trim() }.filterNot { it.isEmpty() || it.startsWith("at ") || it.startsWith("... ") }
        return told.joinToString(" ").ifEmpty { "exit ${answer.code}" }
    }

    private class Answer(val body: String, val code: Int?)

    /** The mark stands at the very end, but the output before it may lack its line break. */
    private fun parse(output: String): Answer {
        val text = output.trimEnd()
        val at = text.lastIndexOf(EXIT_MARK)
        if (at < 0) return Answer(text, null)
        val code = text.substring(at + EXIT_MARK.length).trim().toIntOrNull()
        // Something else follows the last mark: the answer was cut or is not ours.
        return Answer(text.substring(0, at).trimEnd(), code)
    }

    private fun word(value: String): String = if (PLAIN_WORD.matches(value)) value else quote(value)
}

/** The colon separated list in Android's settings. The order and spelling of other people's services never change. */
object AccessibilityListOps {
    /**
     * Reads the answer to a checked [CommandQuoting.READ_ACCESSIBILITY]. Null means it could not be read. Then nothing may
     * be written: a guess would switch off TalkBack or another service somebody depends on.
     */
    fun read(output: String): String? {
        if (CommandQuoting.exitCode(output) != 0) return null
        val list = CommandQuoting.body(output).trim()
        return list.takeIf { entries(it).all(::looksLikeService) }
    }

    fun entries(raw: String?): List<String> =
        if (raw == null || raw.trim() == "null") emptyList() else raw.split(':').map { it.trim() }.filter { it.isNotEmpty() }

    fun contains(raw: String?, component: String): Boolean = entries(raw).any { same(it, component) }

    fun with(raw: String?, component: String): String {
        val list = entries(raw)
        return (if (list.any { same(it, component) }) list else list + component).joinToString(":")
    }

    fun without(raw: String?, component: String): String = entries(raw).filterNot { same(it, component) }.joinToString(":")

    /** Commands that put [component] back. An unknown list ([current] null) gives none. */
    fun restore(current: String?, component: String): List<String> = when {
        current == null -> emptyList()
        contains(current, component) -> listOf(CommandQuoting.ENABLE_ACCESSIBILITY)
        else -> CommandQuoting.writeAccessibility(with(current, component))
    }

    private fun same(a: String, b: String) = full(a) == full(b)

    /** `pkg/.Name` is short for `pkg/pkg.Name`. */
    private fun full(component: String): String {
        val pkg = component.substringBefore('/')
        val name = component.substringAfter('/', "")
        return if (name.startsWith('.')) "$pkg/$pkg$name" else component
    }

    /** An error text with exit code 0 must not pass for a list. */
    private fun looksLikeService(entry: String) = '/' in entry && entry.none { it.isWhitespace() }
}
