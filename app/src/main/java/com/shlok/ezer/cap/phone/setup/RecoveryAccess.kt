package com.shlok.ezer.cap.phone.setup

import android.content.Context
import com.shlok.ezer.core.device.shell.A11yLossRecord
import com.shlok.ezer.core.device.shell.RecoveryConsentStore
import com.shlok.ezer.core.device.shell.RestoreOutcome
import kotlinx.coroutines.flow.StateFlow

/** Narrow contract over recovery settings so `cap.phone` does not depend on `settings`. */
interface RecoveryAccess : RecoveryConsentStore {
    val lastRestore: StateFlow<RestoreOutcome?>
    val lastA11yLoss: StateFlow<A11yLossRecord?>
    var accessibilitySeen: Boolean
    fun recordA11yLoss(record: A11yLossRecord)
    fun recordRestore(outcome: RestoreOutcome)
}

/** Supplied by the app shell in `Application.onCreate()`. */
@Volatile
var recoveryAccessFactory: ((Context) -> RecoveryAccess)? = null
