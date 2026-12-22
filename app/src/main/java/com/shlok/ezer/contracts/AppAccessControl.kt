package com.shlok.ezer.contracts

import android.content.Context

/** Narrow read-only view of app-access denials and sensitive UI hiding for capability services. */
interface AppAccessControl {
    val sensitiveUi: Boolean
    fun isDenied(packageName: String?): Boolean

    interface Owner {
        val appAccessControl: AppAccessControl
    }

    companion object {
        fun ofOrNull(context: Context): AppAccessControl? =
            (context.applicationContext as? Owner)?.appAccessControl
    }
}
