package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.device.access.AppAccessState

/**
 * Evaluates whether an app may be opened, read, or shared to.
 * Fix for spec 9.G / 12.8: when the app access file is unavailable ([AppAccessState.available] == false),
 * fail closed and deny access instead of allowing every blocked app.
 */
object AppAccessGuard {
    const val CODE_BLOCKED = "app_blocked"
    const val CODE_UNVERIFIED = "app_access_unverified"
    const val CODE_PROTECTED = "app_access_protected"
    const val CODE_UNAVAILABLE = "app_access_unavailable"

    private const val MSG_BLOCKED =
        "This app is blocked by the user's app access settings. Do not retry or work around it with shell commands; find another way or tell the user where to allow it."
    private const val MSG_UNVERIFIED =
        "The active app could not be identified while blocked apps exist. Do not retry or work around it with shell commands; ask the user to allow it."
    private const val MSG_UNAVAILABLE =
        "The app access policy could not be read, so app access is blocked for safety. Ask the user to check app access settings."

    fun denial(state: AppAccessState, packageName: String?): AppAccessDenied? {
        if (!state.available) {
            return AppAccessDenied(CODE_UNAVAILABLE, packageName)
        }
        val pkg = packageName?.trim().orEmpty()
        if (pkg.isEmpty()) {
            return if (state.blocked.isNotEmpty()) AppAccessDenied(CODE_UNVERIFIED, null) else null
        }
        if (pkg in state.blocked) {
            return AppAccessDenied(CODE_BLOCKED, pkg)
        }
        return null
    }

    fun canShare(state: AppAccessState, packageName: String): Boolean {
        if (!state.available) return false
        val pkg = packageName.trim()
        return pkg !in state.blocked || pkg in state.shareAllowed
    }

    fun messageFor(code: String): String = when (code) {
        CODE_UNAVAILABLE -> MSG_UNAVAILABLE
        CODE_UNVERIFIED -> MSG_UNVERIFIED
        else -> MSG_BLOCKED
    }

    fun isAppAccessCode(code: String): Boolean =
        code == CODE_BLOCKED || code.startsWith("app_access_")
}
