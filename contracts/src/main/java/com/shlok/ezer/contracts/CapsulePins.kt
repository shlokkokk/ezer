package com.shlok.ezer.contracts

import android.content.Context
import androidx.compose.ui.graphics.vector.ImageVector

/** One capsule shortcut place, as offered when the user pins a mini app. */
class CapsulePlace(val label: String, val icon: ImageVector)

/** Puts mini apps on the capsule and takes them off. */
interface CapsulePins {
    fun isPinned(miniAppId: String): Boolean

    /** The current places in order. [miniAppNames] is read only when a place holds a mini app. */
    fun places(miniAppNames: () -> Map<String, String>): List<CapsulePlace>

    /** Puts the mini app at [index]. Does nothing when it is already on the capsule. */
    fun pin(index: Int, miniAppId: String)
    fun unpin(miniAppId: String)

    interface Owner {
        val capsulePins: CapsulePins
    }

    companion object {
        fun of(context: Context): CapsulePins =
            (context.applicationContext as? Owner)?.capsulePins
                ?: error("Application (${context.applicationContext.javaClass.name}) must implement CapsulePins.Owner")
    }
}
