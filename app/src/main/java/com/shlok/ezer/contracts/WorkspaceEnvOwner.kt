package com.shlok.ezer.contracts

import android.content.Context

/** Narrow provider of per-workspace environment variables for sandbox execution. */
interface WorkspaceEnvOwner {
    fun workspaceEnv(wire: String): Map<String, String>

    companion object {
        fun ofOrNull(context: Context): WorkspaceEnvOwner? =
            context.applicationContext as? WorkspaceEnvOwner
    }
}
