package com.shlok.ezer.cap.phone.shell

/**
 * Moves an app from the user's screen to a hidden one without the user seeing it. Android plays an animation for a move, and the
 * grey background of that animation covers the whole screen it leaves. An app that is hidden first has nothing to animate.
 */
internal object UnseenMove {
    /** [setHidden] and [move] say whether Android did it. The app is never left hidden, also when the move fails. */
    fun run(setHidden: (Boolean) -> Boolean, move: () -> Boolean, stillHidden: () -> Unit): Boolean {
        setHidden(true)
        // Unhiding also when hiding failed: a task that an earlier run left hidden has to come back too.
        val moved = try { move() } finally { if (!setHidden(false)) stillHidden() }
        return moved
    }

    enum class Behind { Kept, LeftHidden, NotMoved }

    /**
     * The way back when a task ends: the app goes to the user's screen, behind the page that is open there. It has to be at the back
     * before it is shown again, in a step of its own. Android shows an app before it puts it in its place when it is asked for both at
     * once, and then the app lies in front for a moment.
     */
    fun behind(setHidden: (Boolean) -> Boolean, move: () -> Boolean, toBack: () -> Boolean): Behind {
        if (!setHidden(true)) return Behind.NotMoved
        if (!move()) {
            setHidden(false)
            return Behind.NotMoved
        }
        toBack()
        return if (setHidden(false) || setHidden(false)) Behind.Kept else Behind.LeftHidden
    }
}
