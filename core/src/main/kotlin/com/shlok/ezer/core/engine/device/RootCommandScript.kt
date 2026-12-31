package com.shlok.ezer.core.engine.device

/**
 * Text that runs the command held in the shell variable `c` as root.
 *
 * The command gets an empty input. The input of the script itself is the leash: as long as Ezer keeps it open the
 * command may run, and when it closes, the whole process group dies. Without a usable `setsid -w` or `kill` the
 * command still runs, only without the leash.
 */
object RootCommandScript {
    val androidScript: String = build(
        shell = "/system/bin/sh",
        killers = listOf("/system/bin/kill", "kill", "/system/bin/toybox kill"),
        sessions = listOf("/system/bin/setsid", "/system/bin/toybox setsid"),
    )

    /** Runs as leader of its own session, so `$$` is also the group. $1 command, $2 kill, $3 shell. No single quotes inside. */
    private const val LEASHED =
        "exec 9<&0 </dev/null; " +
            "( while read -r ez_x <&9; do :; done; \$2 -s KILL -- -\$\$ ) >/dev/null 2>&1 & ez_leash=\$!; " +
            "\"\$3\" -c \"\$1\" 9<&- & " +
            "exec 9<&-; wait \$!; ez_code=\$?; " +
            "{ \$2 -s KILL \$ez_leash; wait \$ez_leash; } >/dev/null 2>&1; exit \$ez_code"

    /** Every candidate is a plain path or name with fixed arguments, tried in this order by really running it. */
    internal fun build(shell: String, killers: List<String>, sessions: List<String>): String {
        val sh = CommandQuoting.quote(shell)
        val findKill = killers.joinToString("") { "[ -n \"\$ez_kill\" ] || { $it -s 0 \$\$ && ez_kill=\"$it\"; } >/dev/null 2>&1; " }
        val runLeashed = sessions.joinToString("") {
            "if [ -n \"\$ez_kill\" ] && $it -w $sh -c : </dev/null >/dev/null 2>&1; then " +
                "exec $it -w $sh -c '$LEASHED' ezer-root \"\$c\" \"\$ez_kill\" $sh; fi; "
        }
        return "ez_kill=; $findKill${runLeashed}exec $sh -c \"\$c\" </dev/null"
    }
}
