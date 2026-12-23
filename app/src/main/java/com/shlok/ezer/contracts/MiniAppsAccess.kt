package com.shlok.ezer.contracts

import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.MiniAppMark
import com.shlok.ezer.core.miniapp.MiniAppPort
import com.shlok.ezer.core.run.RunOrigin
import android.content.Context
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.InstallResult
import com.shlok.ezer.core.miniapp.PackageContent

interface MiniAppsAccess {
    fun indexWanted(origin: RunOrigin, scope: String?, conditionCheck: Boolean): Boolean
    fun index(task: String, conversationId: String, scope: String?): String?
    fun deskIndex(said: String): String?

    /** The port computers use over MCP. */
    val port: MiniAppPort
    suspend fun install(content: PackageContent, origin: AppOrigin): InstallResult

    fun beforeBackup()
    fun beforeRestore()
    fun afterRestore()

    fun toolsWanted(conditionCheck: Boolean): Boolean
    fun taskPort(onMark: (MiniAppMark) -> Unit): MiniAppPort
    fun feedRunTitle(appId: String, goal: String): String?
    fun namesById(): Map<String, String>
    fun manifestOf(appId: String): MiniAppManifest?

    interface Owner {
        val miniAppsAccess: MiniAppsAccess
    }

    companion object {
        fun of(context: Context): MiniAppsAccess =
            (context.applicationContext as? Owner)?.miniAppsAccess
                ?: error("Application (${context.applicationContext.javaClass.name}) must implement MiniAppsAccess.Owner")
    }
}
