package com.shlok.ezer.core.screen.uistate

enum class ScreenState(val wire: String) {
    NORMAL("normal"),
    
    BLANK("blank"),
    
    LOADING("loading"),
    
    PROTECTED("protected"),
    
    CAPTURE_UNAVAILABLE("capture_unavailable"),
    
    NEEDS_HUMAN("needs_human"),
}

data class ScreenCheck(
    val state: ScreenState,
    val currentApp: String?,
    val needsHuman: Boolean,
    val takeoverReason: String? = null,
    val cause: String? = null,
)

data class ScreenFacts(
    val currentApp: String?,
    val hasWindow: Boolean,
    val readableElements: Int,
    val changing: Boolean,
    val blackFrames: List<Boolean>,
    val texts: List<String>,
    val passwordField: Boolean,
    val anyWindow: Boolean = hasWindow,
    val foregroundApp: String? = null,
)

object ScreenDiagnosis {
    
    const val NO_WINDOW = "no window"
    const val UNREADABLE_WINDOW = "unreadable window"
    const val DISPLAY_CAPTURE_UNAVAILABLE = "display_capture_unavailable"
    const val DISPLAY_CAPTURE = "display_capture"
    
    const val UNSUPPORTED_BROWSER = "unsupported_browser"

    private val CAPTCHA = listOf(
        "captcha", "security check", "slide to verify", "drag the slider", "slide to complete", "complete the verification", "verify you are human", "not a robot",
    )
    private val PAYMENT = listOf(
        "payment pin", "enter payment password", "confirm and pay", "place order and pay", "payment password", "confirm payment", "pay now",
        "enter upi pin", "enter your upi pin", "digit upi pin",
    )
    private val SMS_CODE = listOf(
        "sms code", "text me a code", "resend code", "get code", "send code", "verification code",
        "enter otp", "enter the otp", "resend otp", "send otp", "get otp",
    )

    
    fun paymentText(texts: List<String>): String? {
        val text = texts.joinToString("\n").lowercase()
        return PAYMENT.firstOrNull { it in text }
    }

    fun classify(f: ScreenFacts): ScreenCheck {
        val text = f.texts.joinToString("\n").lowercase()
        fun hit(words: List<String>) = words.firstOrNull { it in text }
        fun human(reason: String, cause: String) = ScreenCheck(ScreenState.NEEDS_HUMAN, f.currentApp, true, reason, cause)

        if (f.changing && f.blackFrames.any { it }) {
            return ScreenCheck(ScreenState.LOADING, f.currentApp, false, cause = "black frame while the screen keeps changing")
        }
        val human = when {
            hit(CAPTCHA) != null -> "captcha" to "captcha text: ${hit(CAPTCHA)}"
            hit(PAYMENT) != null -> "payment" to "payment text: ${hit(PAYMENT)}"
            f.passwordField -> "login" to "password field"
            hit(SMS_CODE) != null -> "login" to "verification code text: ${hit(SMS_CODE)}"
            else -> null
        }
        if ((f.hasWindow || f.anyWindow || f.foregroundApp != null) && f.blackFrames.size >= 2 && f.blackFrames.all { it }) {
            val needsHuman = human != null || f.readableElements == 0
            return ScreenCheck(
                ScreenState.CAPTURE_UNAVAILABLE,
                f.currentApp ?: f.foregroundApp,
                needsHuman,
                if (needsHuman) human?.first ?: DISPLAY_CAPTURE else null,
                "frames stay black; secure window and display rendering failure cannot be distinguished",
            )
        }
        human?.let { (reason, cause) -> return human(reason, cause) }
        // Event activity alone is not evidence that usable content is still loading:
        // animations, timers and video can keep emitting events indefinitely.
        if (f.changing && (!f.hasWindow || f.readableElements == 0)) {
            return ScreenCheck(ScreenState.LOADING, f.currentApp, false, cause = "screen keeps changing without readable content")
        }
        if (!f.hasWindow || f.readableElements == 0) {
            val cause = when {
                f.hasWindow -> "no readable elements"
                f.anyWindow || f.foregroundApp != null -> UNREADABLE_WINDOW
                else -> NO_WINDOW
            }
            return ScreenCheck(ScreenState.BLANK, f.currentApp ?: f.foregroundApp, false, cause = cause)
        }
        return ScreenCheck(ScreenState.NORMAL, f.currentApp, false)
    }
}
