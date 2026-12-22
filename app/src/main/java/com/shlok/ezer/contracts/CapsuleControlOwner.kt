package com.shlok.ezer.contracts

import android.content.Context
import com.shlok.ezer.core.screen.user.CapturedScreen

/** Narrow control over the floating capsule overlay without depending on `capsule`. */
interface CapsuleControlOwner {
    fun stopCapsuleNow()
    fun yieldCapsuleToTeaching()
    fun handInToCapsule(shot: CapturedScreen?, words: String, onSentLabel: (String) -> Unit): Boolean

    companion object {
        fun ofOrNull(context: Context): CapsuleControlOwner? =
            context.applicationContext as? CapsuleControlOwner
    }
}
