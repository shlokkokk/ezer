package com.shlok.ezer.contracts

import android.content.Context
import com.shlok.ezer.core.self.SelfPort

/** Factory contract for creating per-run [SelfPort] instances without depending on `EzerApp` or `self`. */
interface SelfPortOwner {
    fun selfPort(conversationId: String, runKey: String): SelfPort

    companion object {
        fun ofOrNull(context: Context): SelfPortOwner? =
            context.applicationContext as? SelfPortOwner
    }
}
