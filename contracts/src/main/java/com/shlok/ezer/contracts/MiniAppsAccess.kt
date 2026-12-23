package com.shlok.ezer.contracts

import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.MiniAppMark
import com.shlok.ezer.core.miniapp.MiniAppPort
import com.shlok.ezer.core.run.RunOrigin
import android.content.Context
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.InstallResult
import com.shlok.ezer.core.miniapp.PackageContent
import kotlinx.coroutines.flow.Flow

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

    /** Like [namesById], but null when the list cannot be read. */
    fun namesOrNull(): Map<String, String>?

    /** Changes when an app is added, edited or removed. */
    val changes: Flow<Any>
    fun open(context: Context, appId: String)

    /** Opens the import page for a package file the user received. */
    fun openImport(context: Context, bytes: ByteArray)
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
