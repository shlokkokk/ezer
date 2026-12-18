package com.shlok.ezer.cap.phone.a11y

import com.shlok.ezer.settings.AppAccessStore

internal fun applyShareChoice(choice: Int, pkg: String, store: AppAccessStore): Boolean = when (choice) {
    1 -> { store.setShareAllowed(pkg, true); true }
    2 -> { store.setBlocked(pkg, false); true }
    else -> false
}
