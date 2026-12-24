package com.shlok.ezer.cap.phone.watch

import com.shlok.ezer.cap.phone.shell.SharedShell
import com.shlok.ezer.diag.EzerLog

/** Android's own notes about pages and windows, without what was opened in them. */
object SystemLines {
    private val EVENTS = listOf(
        "wm_create_task", "wm_create_activity", "wm_new_intent", "wm_task_moved", "wm_task_to_front", "wm_restart_activity", "wm_resume_activity",
        "wm_pause_activity", "wm_stop_activity", "wm_finish_activity", "wm_destroy_activity", "wm_set_resumed_activity", "wm_focused_root_task",
        "wm_activity_launch_time", "wm_relaunch_activity", "wm_relaunch_resume_activity", "wm_on_create_called", "wm_on_resume_called",
        "wm_on_top_resumed_gained_called", "wm_on_stop_called", "configuration_changed", "input_focus",
    )
    private val TAGS = listOf("EzerShell", "ActivityTaskManager", "ActivityManager", "WindowManager", "WindowManagerShell", "ShellTransitions", "StartingWindow", "StartingSurfaceDrawer")

    internal fun command(since: String): String =
        "logcat -d -v threadtime -b main,system,events -T '$since' ${(TAGS + EVENTS).joinToString(" ") { "$it:V" }} '*:S'"

    /** The end of Android's own notes of the last while. Empty when the phone helper is not there. */
    fun latest(shared: SharedShell): String = runCatching {
        val since = EzerLog.stamp(System.currentTimeMillis() - LATEST_MS)
        shared.connected()?.runCommand(command(since) + " | tail -c $LATEST_MAX")?.getString("output")
    }.getOrNull()?.let { clean(it).joinToString("\n") }.orEmpty()

    private const val LATEST_MS = 60 * 60_000L
    private const val LATEST_MAX = 60_000

    private val DATA = Regex("""\bdat=\S+""")
    private val LINK = Regex("""\b[A-Za-z][A-Za-z0-9+.\-]*://[^\s,\]}]+""")
    private val ADDRESS = Regex("""\b(tel|mailto|sms|smsto|mms|mmsto|geo|content|file|data):[^\s,\]}]+""")
    private val COMMAND = Regex("""\bexec .*""")
    private val EVENT = Regex("""^(.*\bwm_\w+\s*: )\[(.*)]\s*$""")

    internal fun clean(output: String): List<String> = output.lineSequence().filter { STAMPED.containsMatchIn(it) }.map(::masked).toList()

    private fun masked(line: String): String {
        // Behind the fifth value come the link a page was opened with and its type.
        val short = EVENT.matchEntire(line)?.let { m -> m.groupValues[1] + "[" + m.groupValues[2].split(',').take(FIELDS).joinToString(",") + "]" } ?: line
        return COMMAND.replace(ADDRESS.replace(LINK.replace(DATA.replace(short, "dat=<link>"), "<link>"), "<link>"), "exec <command>")
    }

    /** All lines in the order of their time. Lines without one stay below the line they belong to. */
    internal fun inOrder(vararg sources: List<String>): List<String> =
        sources.flatMap { lines ->
            var at = ""
            lines.map { line -> if (STAMPED.containsMatchIn(line)) at = line.take(STAMP); at to line }
        }.sortedBy { it.first }.map { it.second }

    private val STAMPED = Regex("""^\d\d-\d\d \d\d:\d\d:\d\d\.\d{3}""")
    private const val STAMP = 18
    private const val FIELDS = 5
}
