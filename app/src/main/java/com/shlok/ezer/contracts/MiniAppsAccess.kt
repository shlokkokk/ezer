package com.shlok.ezer.contracts

import com.shlok.ezer.core.miniapp.MiniAppMark
import com.shlok.ezer.core.miniapp.MiniAppPort
import com.shlok.ezer.core.run.RunOrigin

interface MiniAppsAccess {
    fun indexWanted(origin: RunOrigin, scope: String?, conditionCheck: Boolean): Boolean
    fun index(task: String, conversationId: String, scope: String?): String?
    fun toolsWanted(conditionCheck: Boolean): Boolean
    fun taskPort(onMark: (MiniAppMark) -> Unit): MiniAppPort
    fun feedRunTitle(appId: String, goal: String): String?

    interface Owner {
        val miniAppsAccess: MiniAppsAccess
    }
}
