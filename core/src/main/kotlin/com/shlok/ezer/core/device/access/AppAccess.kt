package com.shlok.ezer.core.device.access

data class AppAccessState(
    val blocked: Set<String> = emptySet(),
    val shareAllowed: Set<String> = emptySet(),
    /** False when the saved choices cannot be read. Nobody knows then which apps are blocked, so all are until the user resets the page. */
    val available: Boolean = true,
    val revision: Long = 0,
) {
    /** Whether any app may be off limits. */
    val limits: Boolean get() = !available || blocked.isNotEmpty()

    fun isBlocked(packageName: String): Boolean = !available || packageName in blocked

    fun denial(packageName: String?): AppAccessDenied? = when {
        !available -> AppAccessDenied("app_access_unreadable", packageName)
        packageName.isNullOrBlank() && blocked.isNotEmpty() -> AppAccessDenied("app_access_unverified", null)
        packageName in blocked -> AppAccessDenied("app_blocked", packageName)
        else -> null
    }

    fun canShare(packageName: String): Boolean = packageName !in blocked || packageName in shareAllowed
}

fun interface AppAccessPolicy {
    fun current(): AppAccessState

    companion object {
        val ALLOW = AppAccessPolicy { AppAccessState() }
    }
}

class AppAccessDenied(val code: String, val packageName: String?) : RuntimeException(
    when (code) {
        "app_blocked" ->
            "Application $packageName is disabled by the user in Application access. Do not retry it, read it again, or try to bypass this with shell or another app. " +
                "Reconsider the plan: if another app, screen, share target or web route can still achieve the user's goal, continue there. " +
                "If this app is required, stop and tell the user plainly that this app is disabled in Settings › Safety and privacy › App access and can be allowed there; do not repeat this error or show its code."
        "app_access_unreadable" ->
            "The saved list of blocked apps cannot be read, so every app is blocked for now to protect the ones the user had blocked. Do not try another app, shell or another way around this. " +
                "Stop and tell the user plainly this reason, and that Settings › Safety and privacy › App access has a button to reset the list; do not show this code."
        "app_access_protected" ->
            "This is an authorization or screen-sharing interface that only the user may operate. Stop and ask the user to handle this step. Do not tap or type here."
        else ->
            "Cannot verify which application is in front. This operation was not performed and no permission was changed. Observe the screen again to identify the app; if it stays uncertain, stop and ask the user."
    },
) {
    companion object {
        
        fun isAppAccessCode(code: String): Boolean = code == "app_blocked" || code.startsWith("app_access_")
    }
}
