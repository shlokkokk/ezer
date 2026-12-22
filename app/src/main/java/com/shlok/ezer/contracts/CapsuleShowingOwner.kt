package com.shlok.ezer.contracts

import android.content.Context
import kotlinx.coroutines.flow.StateFlow

/** Exposes whether the floating capsule UI is currently visible so notifications can stay quiet. */
interface CapsuleShowingOwner {
    val capsuleShowing: StateFlow<Boolean>

    companion object {
        fun ofOrNull(context: Context): CapsuleShowingOwner? =
            context.applicationContext as? CapsuleShowingOwner
    }
}
