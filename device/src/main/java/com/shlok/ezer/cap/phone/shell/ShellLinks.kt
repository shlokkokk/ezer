package com.shlok.ezer.cap.phone.shell

import com.shlok.ezer.core.engine.tool.LinkRules

internal object ShellLinks {
    
    fun refuse(action: String?, uri: String?, pkg: String?): Int? =
        if (LinkRules.check(action, uri, pkg) != null) ShellService.START_INVALID_LINK else null

    
    fun inUse(candidates: List<String>, onMainScreen: Set<String>): Boolean =
        candidates.isEmpty() || candidates.any { it in onMainScreen }
}
