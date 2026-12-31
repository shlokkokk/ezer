package com.shlok.ezer.core.engine.safety.gate

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot

/** Finds shell commands that do what a tool of its own is there for. That tool shows the owner what happens; the shell would not. */
internal object CommandSteer {
    enum class Purpose(val feedbackKey: String) {
        Gesture("system_command.use_tap"), Type("system_command.use_type"), Key("system_command.use_key"), Launch("system_command.use_launch"),
        Share("system_command.use_share"), AppAction("system_command.use_app_action"), Call("system_command.use_call"),
    }

    private const val START = "(?:^|[;&|(\\s/])"
    private const val SOURCES = "touchscreen|touchpad|keyboard|mouse|stylus|trackball|dpad|gamepad|joystick|rotaryencoder|touchnavigation"
    private val INPUT = Regex(START + "input\\s+(?:(?:$SOURCES)\\s+)?(?:-d\\s+(\\S+)\\s+)?([a-z]+)")
    private val LAUNCH = Regex("$START(?:am\\s+start(?:-activity)?\\b|cmd\\s+activity\\s+start(?:-activity)?\\b|monkey\\s+(?:.*\\s)?-p\\s)")
    private val RESET = Regex("$START(?:pm|cmd\\s+package)\\s+(?:--?\\S+\\s+(?:\\d+\\s+)?)*(?:uninstall|clear)\\b")
    private val APP_ACTION = Regex("\\bapp_function\\s+(?:execute-app-function|set-enabled)\\b")
    private val SENDS = Regex("(?:android\\.intent\\.action\\.|-a\\s+)SEND(?![A-Za-z_])")
    private val CALLS = Regex("(?:android\\.intent\\.action\\.|-a\\s+)CALL(?:_PRIVILEGED|_EMERGENCY)?(?![A-Za-z_])")

    /** The share tool cannot hand over files. */
    private const val WITH_FILE = "android.intent.extra.STREAM"
    private val TOUCHES = setOf("tap", "swipe", "draganddrop", "motionevent", "press", "roll")
    private val KEYS = setOf("keyevent", "keycombination")
    private val NEVER = setOf(Purpose.Share, Purpose.AppAction, Purpose.Call)

    private class Input(val display: String?, val kind: String)

    fun purpose(command: String): Purpose? {
        val said = plain(command)
        val kinds = inputs(said).map { it.kind }
        val launches = LAUNCH.containsMatchIn(said)
        return when {
            APP_ACTION.containsMatchIn(said) -> Purpose.AppAction
            launches && CALLS.containsMatchIn(said) -> Purpose.Call
            launches && SENDS.containsMatchIn(said) && WITH_FILE !in said -> Purpose.Share
            "text" in kinds -> Purpose.Type
            kinds.any(TOUCHES::contains) -> Purpose.Gesture
            kinds.any(KEYS::contains) -> Purpose.Key
            launches -> Purpose.Launch
            else -> null
        }
    }

    /** Never run from the shell, so nobody has to be asked about it. */
    fun always(purpose: Purpose?): Boolean = purpose in NEVER

    /** [steered]: the tools for touching are there to be used instead. */
    fun refuses(purpose: Purpose?, steered: Boolean): Boolean = always(purpose) || steered && purpose != null && purpose != Purpose.Type

    fun touchesScreen(command: String): Boolean = acting(command).isNotEmpty()

    /**
     * A touch or a key that would get past the checks of the tools for it: on another display than that of the task, or on a screen with
     * something they would ask about.
     */
    fun touchesUnseen(command: String, screen: ScreenSnapshot?): Boolean {
        val inputs = acting(command)
        return inputs.isNotEmpty() && (screen == null || inputs.any { it.display == null || it.display == "0" } || IrreversibleDetector.hasIrreversible(screen, keys = inputs.any { it.kind in KEYS }))
    }

    /** Removes an app or all of its data. */
    fun resetsApp(command: String): Boolean = RESET.containsMatchIn(plain(command))

    private fun acting(command: String) = inputs(plain(command)).filter { it.kind in TOUCHES || it.kind in KEYS }
    private fun inputs(said: String) = INPUT.findAll(said).map { m -> Input(m.groupValues[1].ifEmpty { null }, m.groupValues[2]) }.toList()

    /** Quotes and backslashes in a word mean nothing to the shell. */
    private fun plain(command: String) = command.filterNot { it in "\"'\\" }
}
