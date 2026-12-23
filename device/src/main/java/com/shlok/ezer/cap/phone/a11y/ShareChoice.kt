package com.shlok.ezer.cap.phone.a11y

import com.shlok.ezer.contracts.ScreenShareAccess

internal fun applyShareChoice(choice: Int, pkg: String, store: ScreenShareAccess): Boolean = when (choice) {
    1 -> { store.setShareAllowed(pkg, true); true }
    2 -> { store.setBlocked(pkg, false); true }
    else -> false
}
