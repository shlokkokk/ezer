package com.shlok.ezer.core.engine.screen

enum class ScreenState(val wire: String) {
    NORMAL("normal"), PROTECTED("protected"), LOADING("loading"), BLANK("blank"), CAPTURE_UNAVAILABLE("capture_unavailable"), NEEDS_HUMAN("needs_human"),
}

/** What was seen of the screen. [blackFrames]: whether each of the pictures taken was black. [anyWindow]: there is a window, even if it cannot be read. */
data class ScreenFacts(
    val currentApp: String?, val hasWindow: Boolean, val readableElements: Int, val changing: Boolean, val blackFrames: List<Boolean>, val texts: List<String>, val passwordField: Boolean,
    val anyWindow: Boolean = hasWindow, val foregroundApp: String? = null,
)

/** [takeoverReason]: what the user is asked to do. [cause]: why the screen is as it is. */
data class ScreenCheck(val state: ScreenState, val currentApp: String?, val needsHuman: Boolean, val takeoverReason: String? = null, val cause: String? = null)

/** What is the matter with a screen one gets nowhere on. */
object ScreenDiagnosis {
    const val NO_WINDOW: String = "no window"
    const val UNREADABLE_WINDOW: String = "unreadable window"
    const val DISPLAY_CAPTURE_UNAVAILABLE: String = "display_capture_unavailable"
    const val DISPLAY_CAPTURE: String = "display_capture"
    const val UNSUPPORTED_BROWSER: String = "unsupported_browser"

    private val CAPTCHA = listOf("security check", "slide to verify", "drag the slider", "slide to complete", "complete the verification", "verify you are human", "not a robot")
    private val PAYMENT = listOf("payment pin", "enter payment password", "confirm and pay", "place order and pay", "payment password", "confirm payment", "pay now", "enter upi pin", "enter your upi pin", "digit upi pin")
    private val LOGIN = listOf("sms code", "text me a code", "resend code", "get code", "send code", "verification code", "enter otp", "enter the otp", "resend otp", "send otp", "get otp")

    fun classify(f: ScreenFacts): ScreenCheck {
        // Where nothing can be read, the app that ought to be in front is better than none.
        val unread = f.currentApp ?: f.foregroundApp
        val anyWindow = f.hasWindow || f.anyWindow || f.foregroundApp != null
        fun check(state: ScreenState, human: String? = null, cause: String? = null, app: String? = f.currentApp) = ScreenCheck(state, app, human != null, human, cause)
        val black = f.blackFrames.size > 1 && f.blackFrames.all { it }
        val (human, why) = human(f)
        return when {
            f.changing && f.blackFrames.any { it } -> check(ScreenState.LOADING, cause = "black frame while the screen keeps changing")
            black && anyWindow ->
                check(ScreenState.CAPTURE_UNAVAILABLE, human ?: DISPLAY_CAPTURE.takeIf { f.readableElements == 0 }, "frames stay black; secure window and display rendering failure cannot be distinguished", unread)
            human != null -> check(ScreenState.NEEDS_HUMAN, human, why)
            f.changing && (f.readableElements == 0 || !f.hasWindow) -> check(ScreenState.LOADING, cause = "screen keeps changing without readable content")
            !f.hasWindow -> check(ScreenState.BLANK, cause = if (anyWindow) UNREADABLE_WINDOW else NO_WINDOW, app = unread)
            f.readableElements == 0 -> check(ScreenState.BLANK, cause = "no readable elements", app = unread)
            else -> check(ScreenState.NORMAL)
        }
    }

    /** The first of [texts] that asks for a payment, or null. */
    fun paymentText(texts: List<String>): String? = found(PAYMENT, texts)

    private fun human(f: ScreenFacts): Pair<String?, String?> {
        found(CAPTCHA, f.texts)?.let { return "captcha" to "captcha text: $it" }
        paymentText(f.texts)?.let { return "payment" to "payment text: $it" }
        if (f.passwordField) return "login" to "password field"
        return found(LOGIN, f.texts)?.let { "login" to "verification code text: $it" } ?: (null to null)
    }

    private fun found(words: List<String>, texts: List<String>): String? = texts.joinToString("\n").lowercase().let { all -> words.firstOrNull { it in all } }
}
