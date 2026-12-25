package com.shlok.ezer.core.safety.gate

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot

internal object CommandSteer {
    enum class Purpose(val feedbackKey: String) {
        Gesture("system_command.use_tap"), Type("system_command.use_type"), Key("system_command.use_key"), Launch("system_command.use_launch"),
        Share("system_command.use_share"), AppAction("system_command.use_app_action"), Call("system_command.use_call"),
    }

    
    fun refuses(purpose: Purpose?, steered: Boolean): Boolean =
        always(purpose) || (purpose != null && purpose != Purpose.Type && steered)

    /** Never run from the shell, so nobody has to be asked about it. */
    fun always(purpose: Purpose?): Boolean = purpose == Purpose.Share || purpose == Purpose.AppAction || purpose == Purpose.Call

    /**
     * A touch or a key that passes the check of the dedicated tools: it goes to another display than the task's own, or the screen has
     * something on it that they would judge.
     */
    fun touchesUnseen(command: String, screen: ScreenSnapshot?): Boolean {
        val touches = touches(command)
        if (touches.isEmpty()) return false
        if (screen == null || touches.any { it.groupValues[1].isEmpty() || it.groupValues[1].trim().substringAfterLast(' ') == "0" }) return true
        return IrreversibleDetector.hasIrreversible(screen, keys = touches.any { it.groupValues[2] in KEYS })
    }

    fun touchesScreen(command: String): Boolean = touches(command).isNotEmpty()

    private fun touches(command: String) = INPUT.findAll(plain(command)).filter { it.groupValues[2] in GESTURES || it.groupValues[2] in KEYS }.toList()

    /** What the shell makes of quotes and backslashes in a word: nothing. */
    private fun plain(command: String) = command.filterNot { it in "\"'\\" }

    /** Removes an app or all of its data. */
    fun resetsApp(command: String): Boolean = RESET.containsMatchIn(plain(command))

    private val RESET = Regex("""(?:^|[;&|(\s/])(?:pm|cmd\s+package)\s+(?:uninstall|clear)\b""")

    
    private val INPUT = Regex("""(?:^|[;&|(\s/])input\s+(?:(?:touchscreen|touchpad|keyboard|mouse|stylus|trackball|dpad|gamepad|joystick|rotaryencoder|touchnavigation)\s+)?(-d\s+\S+\s+)?([a-z]+)""")
    private val LAUNCH = Regex("""(?:^|[;&|(\s/])(?:am\s+(?:start|start-activity)\b|cmd\s+activity\s+start(?:-activity)?\b|monkey\s+(?:.*\s)?-p\s)""")
    private val GESTURES = setOf("tap", "swipe", "draganddrop", "motionevent", "press", "roll")
    private val KEYS = setOf("keyevent", "keycombination")
    
    private val SHARE = Regex("""(?:android\.intent\.action\.SEND|-a\s+["']?SEND)(?![A-Za-z_])""")
    
    private val CALL = Regex("""(?:android\.intent\.action\.CALL|-a\s+CALL)(?:_PRIVILEGED|_EMERGENCY)?(?![A-Za-z_])""")

    /** Run from the shell, an action would skip the checks of phone_action_run. */
    private val APP_ACTION = Regex("""\bapp_function\s+(?:execute-app-function|set-enabled)\b""")

    private const val STREAM = "android.intent.extra.STREAM"

    
    fun purpose(command: String): Purpose? {
        val said = plain(command)
        val subs = INPUT.findAll(said).map { it.groupValues[2] }.toSet()
        val launches = LAUNCH.containsMatchIn(said)
        return when {
            APP_ACTION.containsMatchIn(said) -> Purpose.AppAction
            launches && CALL.containsMatchIn(said) -> Purpose.Call
            launches && SHARE.containsMatchIn(said) && STREAM !in command -> Purpose.Share
            "text" in subs -> Purpose.Type
            subs.any { it in GESTURES } -> Purpose.Gesture
            subs.any { it in KEYS } -> Purpose.Key
            launches -> Purpose.Launch
            else -> null
        }
    }
}
