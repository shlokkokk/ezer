package com.shlok.ezer.contracts

import android.content.Context
import com.shlok.ezer.core.engine.screen.user.CapturedScreen

/** Narrow control over the floating capsule overlay without depending on `capsule`. */
interface CapsuleControlOwner {
    fun stopCapsuleNow()
    fun yieldCapsuleToTeaching()
    /** [onSent] gets a function that turns the owner's words into the line saying where they went. */
    fun handInToCapsule(shot: CapturedScreen?, words: String, onSent: (line: (String) -> String) -> Unit): Boolean

    companion object {
        fun ofOrNull(context: Context): CapsuleControlOwner? =
            context.applicationContext as? CapsuleControlOwner
    }
}
