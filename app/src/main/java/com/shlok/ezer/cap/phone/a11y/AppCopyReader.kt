package com.shlok.ezer.cap.phone.a11y

import com.shlok.ezer.cap.phone.shell.ShellService
import com.shlok.ezer.core.screen.uistate.AppCopies
import com.shlok.ezer.core.screen.uistate.AppCopy
import com.shlok.ezer.core.screen.uistate.AppProfiles
import com.shlok.ezer.core.screen.uistate.UserProfile
import com.shlok.ezer.shell.IEzerShell

internal object AppCopyReader {
    
    val myUser: Int get() = android.os.Process.myUid() / 100_000 // UserHandle.PER_USER_RANGE

    
    fun read(shell: IEzerShell, apps: List<Pair<String, String>>): List<AppCopy>? {
        val ids = shell.appCopyUsers()?.getIntArray(ShellService.KEY_COPY_USERS) ?: return null
        if (ids.isEmpty()) return emptyList()
        val names = AppProfiles.parseUsers(shell.listUsers().orEmpty()).associate { it.id to it.name }
        val packages = ids.associateWith { AppProfiles.parsePackages(shell.listPackages(it) ?: return null) }
        return AppCopies.copies(apps, ids.map { UserProfile(it, names[it].orEmpty(), running = true) }, packages)
    }
}
