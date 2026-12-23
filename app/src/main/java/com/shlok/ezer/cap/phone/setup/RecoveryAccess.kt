package com.shlok.ezer.cap.phone.setup

import android.content.Context
import com.shlok.ezer.contracts.RecoveryAccess

/** Supplied by the app shell in `Application.onCreate()`. */
@Volatile
var recoveryAccessFactory: ((Context) -> RecoveryAccess)? = null
