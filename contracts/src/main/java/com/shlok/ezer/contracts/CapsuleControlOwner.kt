package com.shlok.ezer.contracts

import android.content.Context
import com.shlok.ezer.core.engine.screen.user.CapturedScreen

/** Narrow control over the floating capsule overlay without depending on `capsule`. */
interface CapsuleControlOwner {
    fun stopCapsuleNow()
    fun yieldCapsuleToTeaching()
    /** The chat of the task that words would go to now, or null when they begin a new chat. Asked when the user starts, not when they end. */
    fun taskForWords(): String?

    /** [task] comes from [taskForWords]. [onSent] gets a function that turns the owner's words into the line saying where they went. */
    fun handInToCapsule(shot: CapturedScreen?, words: String, task: String?, onSent: (line: (String) -> String) -> Unit): Boolean

    companion object {
        fun ofOrNull(context: Context): CapsuleControlOwner? =
            context.applicationContext as? CapsuleControlOwner
    }
}
