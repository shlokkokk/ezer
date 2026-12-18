package com.shlok.ezer.cap.phonedata

import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged

internal object PhoneDataAutoGrant {
    suspend fun watch(status: Flow<BuiltinShellStatus>, grant: suspend () -> Unit) {
        status.distinctUntilChanged().collect { s ->
            if (s == BuiltinShellStatus.Running) runCatching { grant() }
        }
    }
}
