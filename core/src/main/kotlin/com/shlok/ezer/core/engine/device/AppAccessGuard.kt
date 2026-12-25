package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.device.access.AppAccessState

/** Which apps the AI may touch. What cannot be verified is refused, and an unreadable list blocks every app. */
object AppAccessGuard {
    const val CODE_BLOCKED = "app_blocked"
    private const val FAMILY = "app_access_"
    const val CODE_UNVERIFIED = "${FAMILY}unverified"
    const val CODE_PROTECTED = "${FAMILY}protected"
    const val CODE_UNAVAILABLE = "${FAMILY}unreadable"

    /** The message of the result says why, in words for the model. */
    fun denial(state: AppAccessState, packageName: String?): AppAccessDenied? {
        val code = when {
            !state.available -> CODE_UNAVAILABLE
            packageName.isNullOrBlank() -> CODE_UNVERIFIED.takeIf { state.blocked.isNotEmpty() }
            packageName in state.blocked -> CODE_BLOCKED
            else -> null
        }
        return code?.let { AppAccessDenied(it, packageName.takeIf { _ -> code != CODE_UNVERIFIED }) }
    }

    fun canShare(state: AppAccessState, packageName: String): Boolean =
        state.available && (packageName !in state.blocked || packageName in state.shareAllowed)

    /** The agent loop does not try again on these. */
    fun isAppAccessCode(code: String): Boolean = code == CODE_BLOCKED || code.startsWith(FAMILY)
}
