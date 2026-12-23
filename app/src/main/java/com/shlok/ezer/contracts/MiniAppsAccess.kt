package com.shlok.ezer.contracts

import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.MiniAppMark
import com.shlok.ezer.core.miniapp.MiniAppPort
import com.shlok.ezer.core.run.RunOrigin

interface MiniAppsAccess {
    fun indexWanted(origin: RunOrigin, scope: String?, conditionCheck: Boolean): Boolean
    fun index(task: String, conversationId: String, scope: String?): String?
    fun deskIndex(said: String): String?
    fun toolsWanted(conditionCheck: Boolean): Boolean
    fun taskPort(onMark: (MiniAppMark) -> Unit): MiniAppPort
    fun feedRunTitle(appId: String, goal: String): String?
    fun namesById(): Map<String, String>
    fun manifestOf(appId: String): MiniAppManifest?

    interface Owner {
        val miniAppsAccess: MiniAppsAccess
    }
}
