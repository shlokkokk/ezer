package com.shlok.ezer.contracts

/** Narrow contract used by the screen-share consent overlay so `cap` does not depend on `settings`. */
interface ScreenShareAccess {
    fun protectUi(): AutoCloseable
    fun setShareAllowed(pkg: String, allowed: Boolean)
    fun setBlocked(pkg: String, blocked: Boolean)
}
